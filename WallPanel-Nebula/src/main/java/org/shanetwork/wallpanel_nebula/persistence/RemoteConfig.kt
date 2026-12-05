/*
 * Copyright (c) 2026 WallPanel
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed
 * under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.shanetwork.wallpanel_nebula.persistence

import org.json.JSONObject
import timber.log.Timber
import org.shanetwork.wallpanel_nebula.utils.MqttUtils.Companion.STATE_DARK_THEME
import org.shanetwork.wallpanel_nebula.utils.MqttUtils.Companion.STATE_INACTIVITY_TIME
import org.shanetwork.wallpanel_nebula.utils.MqttUtils.Companion.STATE_LOCKDOWN
import org.shanetwork.wallpanel_nebula.utils.MqttUtils.Companion.STATE_PREVENT_SLEEP
import org.shanetwork.wallpanel_nebula.utils.MqttUtils.Companion.STATE_SCREENSAVER_DIM
import org.shanetwork.wallpanel_nebula.utils.MqttUtils.Companion.STATE_SCREENSAVER_MODE
import org.shanetwork.wallpanel_nebula.utils.MqttUtils.Companion.STATE_SCREENSAVER_URL

/**
 * The screensaver as one choice. The settings screen keeps it as four switches, of which
 * dim, web and wallpaper exclude each other and the clock can sit on top of the wallpaper.
 */
enum class ScreenSaverMode(val id: String) {
    OFF("off"),
    CLOCK("clock"),
    DIM("dim"),
    WALLPAPER("wallpaper"),
    WEB("web");

    companion object {
        fun parse(value: String): ScreenSaverMode? = values().firstOrNull { it.id == value.trim().lowercase() }

        /** In the order the browser picks one when more than one switch is on. */
        fun of(configuration: Configuration): ScreenSaverMode = when {
            configuration.hasDimScreenSaver -> DIM
            configuration.webScreenSaver -> WEB
            configuration.hasScreenSaverWallpaper -> WALLPAPER
            configuration.hasClockScreenSaver -> CLOCK
            else -> OFF
        }
    }
}

/**
 * RemoteConfig supports exporting all application settings (App, Camera, HTTP, MQTT, Sensors,
 * Voice, Browser, ScreenSaver, etc.) in `getJson()` / `exportAll()` and updating any of them
 * in `apply()`.
 */
class RemoteConfig(private val configuration: Configuration) {

    /** Applies what [settings] holds and returns the keys that took. */
    fun apply(settings: JSONObject): Set<String> {
        val applied = mutableSetOf<String>()
        for (key in settings.keys()) {
            val value = settings.opt(key)
            val ok = when (key) {
                // Screensaver / basic state
                STATE_SCREENSAVER_MODE -> (value as? String)?.let { ScreenSaverMode.parse(it) }?.let { setMode(it); true }
                STATE_INACTIVITY_TIME -> number(value)
                    ?.takeIf { it in MIN_INACTIVITY_SECONDS..MAX_INACTIVITY_SECONDS }
                    ?.let { configuration.inactivityTime = it * 1000L; true }
                STATE_SCREENSAVER_DIM -> number(value)
                    ?.takeIf { it in 0..MAX_DIM }
                    ?.let { configuration.screenSaverDimValue = it.toInt(); true }
                STATE_PREVENT_SLEEP -> bool(value)?.let { configuration.appPreventSleep = it; true }
                STATE_DARK_THEME -> bool(value)?.let { configuration.useDarkTheme = it; true }
                STATE_LOCKDOWN -> bool(value)?.let { configuration.appLockdown = it; true }
                STATE_SCREENSAVER_URL -> (value as? String)?.trim()?.takeIf { it.isNotEmpty() }
                    ?.let { configuration.webScreenSaverUrl = it; true }

                // App settings
                "appLaunchUrl" -> (value as? String)?.let { configuration.appLaunchUrl = it; true }
                "useDarkTheme" -> bool(value)?.let { configuration.useDarkTheme = it; true }
                "settingsTransparent" -> bool(value)?.let { configuration.settingsTransparent = it; true }
                "settingsDisabled" -> bool(value)?.let { configuration.settingsDisabled = it; true }
                "appDisableNotifications" -> bool(value)?.let { configuration.appDisableNotifications = it; true }
                "appLockdown" -> bool(value)?.let { configuration.appLockdown = it; true }

                // Camera
                "cameraEnabled" -> bool(value)?.let { configuration.cameraEnabled = it; true }
                "cameraId" -> number(value)?.let { configuration.cameraId = it.toInt(); true }
                "cameraMotionEnabled" -> bool(value)?.let { configuration.cameraMotionEnabled = it; true }
                "cameraMotionLeniency" -> number(value)?.let { configuration.cameraMotionLeniency = it.toInt(); true }
                "cameraFaceEnabled" -> bool(value)?.let { configuration.cameraFaceEnabled = it; true }
                "cameraFaceSize" -> number(value)?.let { configuration.cameraFaceSize = it.toInt(); true }
                "cameraQRCodeEnabled" -> bool(value)?.let { configuration.cameraQRCodeEnabled = it; true }
                "cameraRotate" -> number(value)?.let { configuration.cameraRotate = it.toFloat(); true }

                // HTTP
                "httpEnabled" -> bool(value)?.let { configuration.setHttpMJPEGEnabled(it); true }
                "httpMJPEGEnabled" -> bool(value)?.let { configuration.setHttpMJPEGEnabled(it); true }
                "httpToken" -> (value as? String)?.let { configuration.httpToken = it; true }

                // MQTT
                "mqttEnabled" -> bool(value)?.let { configuration.mqttEnabled = it; true }
                "mqttVersion" -> (value as? String)?.let { configuration.mqttVersion = it; true }
                "mqttBroker" -> (value as? String)?.let { configuration.mqttBroker = it; true }
                "mqttServerPort" -> number(value)?.let { configuration.mqttServerPort = it.toInt(); true }
                "mqttBaseTopic" -> (value as? String)?.let { configuration.mqttBaseTopic = it; true }
                "mqttClientId" -> (value as? String)?.let { configuration.mqttClientId = it; true }
                "mqttUsername" -> (value as? String)?.let { configuration.mqttUsername = it; true }

                // Browser
                "browserRefreshDisconnect" -> bool(value)?.let { configuration.browserRefreshDisconnect = it; true }
                "browserRefresh" -> bool(value)?.let { configuration.browserRefresh = it; true }
                "useGeckoView" -> bool(value)?.let { configuration.useGeckoView = it; true }

                // ScreenSaver / Brightness
                "screenBrightness" -> number(value)?.let { configuration.screenBrightness = it.toInt(); true }
                "useScreenBrightness" -> bool(value)?.let { configuration.useScreenBrightness = it; true }

                else -> {
                    Timber.w("The config command cannot change $key")
                    continue
                }
            }
            if (ok == true) {
                applied += key
            } else {
                Timber.w("Ignoring config $key: $value is not a value it takes")
            }
        }
        return applied
    }

    /** Adds the current values to the application state, where the Home Assistant entities read them. */
    fun putState(state: JSONObject) {
        state.put(STATE_SCREENSAVER_MODE, ScreenSaverMode.of(configuration).id)
        state.put(STATE_INACTIVITY_TIME, configuration.inactivityTime / 1000)
        state.put(STATE_SCREENSAVER_DIM, configuration.screenSaverDimValue)
        state.put(STATE_PREVENT_SLEEP, configuration.appPreventSleep)
        state.put(STATE_DARK_THEME, configuration.useDarkTheme)
        state.put(STATE_LOCKDOWN, configuration.appLockdown)
    }

    /** Exports all application settings (App, Camera, HTTP, MQTT, Sensors, Voice, Browser, ScreenSaver, etc.) as a JSON object. */
    fun exportAll(): JSONObject {
        val json = JSONObject()
        // App
        json.put("appLaunchUrl", configuration.appLaunchUrl)
        json.put("appPreventSleep", configuration.appPreventSleep)
        json.put("appReturnMinutes", configuration.appReturnMinutes)
        json.put("settingsCodeRequired", configuration.settingsCodeRequired)
        json.put("useDarkTheme", configuration.useDarkTheme)
        json.put("settingsTransparent", configuration.settingsTransparent)
        json.put("settingsDisabled", configuration.settingsDisabled)
        json.put("appDisableNotifications", configuration.appDisableNotifications)
        json.put("appLockdown", configuration.appLockdown)
        json.put("fullScreen", configuration.fullScreen)

        // Camera
        json.put("cameraEnabled", configuration.cameraEnabled)
        json.put("cameraId", configuration.cameraId)
        json.put("cameraMotionEnabled", configuration.cameraMotionEnabled)
        json.put("cameraMotionLeniency", configuration.cameraMotionLeniency)
        json.put("cameraFaceEnabled", configuration.cameraFaceEnabled)
        json.put("cameraFaceSize", configuration.cameraFaceSize)
        json.put("cameraQRCodeEnabled", configuration.cameraQRCodeEnabled)
        json.put("cameraRotate", configuration.cameraRotate.toDouble())
        json.put("cameraMirror", configuration.cameraMirror)

        // HTTP
        json.put("httpEnabled", configuration.httpEnabled)
        json.put("httpPort", configuration.httpPort)
        json.put("httpRestEnabled", configuration.httpRestEnabled)
        json.put("httpShellEnabled", configuration.httpShellEnabled)
        json.put("httpMJPEGEnabled", configuration.httpMJPEGEnabled)
        json.put("httpToken", configuration.httpToken)

        // MQTT
        json.put("mqttEnabled", configuration.mqttEnabled)
        json.put("mqttVersion", configuration.mqttVersion)
        json.put("mqttBroker", configuration.mqttBroker)
        json.put("mqttServerPort", configuration.mqttServerPort)
        json.put("mqttBaseTopic", configuration.mqttBaseTopic)
        json.put("mqttClientId", configuration.mqttClientId)
        json.put("mqttUsername", configuration.mqttUsername)
        json.put("mqttSensorFrequency", configuration.mqttSensorFrequency)
        json.put("mqttDiscovery", configuration.mqttDiscovery)

        // Sensors
        json.put("sensorsEnabled", configuration.sensorsEnabled)
        json.put("sensorsProximityWake", configuration.sensorsProximityWake)

        // Voice
        json.put("voiceEnabled", configuration.voiceEnabled)

        // Browser
        json.put("browserSwipeNavigation", configuration.browserSwipeNavigation)
        json.put("browserNavButtons", configuration.browserNavButtons)
        json.put("browserThirdPartyCookies", configuration.browserThirdPartyCookies)
        json.put("browserRemoteDebugging", configuration.browserRemoteDebugging)
        json.put("browserLoginUsername", configuration.browserLoginUsername)
        json.put("hardwareAccelerated", configuration.hardwareAccelerated)
        json.put("browserRefreshDisconnect", configuration.browserRefreshDisconnect)
        json.put("browserRefresh", configuration.browserRefresh)
        json.put("useGeckoView", configuration.useGeckoView)

        // ScreenSaver / Brightness
        json.put(STATE_SCREENSAVER_MODE, ScreenSaverMode.of(configuration).id)
        json.put(STATE_INACTIVITY_TIME, configuration.inactivityTime / 1000)
        json.put(STATE_SCREENSAVER_DIM, configuration.screenSaverDimValue)
        json.put(STATE_SCREENSAVER_URL, configuration.webScreenSaverUrl)
        json.put("screenBrightness", configuration.screenBrightness)
        json.put("useScreenBrightness", configuration.useScreenBrightness)

        return json
    }

    /** Returns the current settings as a JSON object (alias / superset of putState / exportAll). */
    fun getJson(): JSONObject {
        return exportAll()
    }

    /**
     * Sets the switches the same way the settings screen does. The clock is left alone for
     * dim and web, which never show it, so going back to the wallpaper keeps a clock on it.
     */
    private fun setMode(mode: ScreenSaverMode) {
        configuration.hasDimScreenSaver = mode == ScreenSaverMode.DIM
        configuration.webScreenSaver = mode == ScreenSaverMode.WEB
        configuration.hasScreenSaverWallpaper = mode == ScreenSaverMode.WALLPAPER
        when (mode) {
            ScreenSaverMode.OFF -> configuration.hasClockScreenSaver = false
            ScreenSaverMode.CLOCK -> configuration.hasClockScreenSaver = true
            else -> {}
        }
    }

    // Home Assistant renders numbers into the payload, people typing a command send either
    private fun number(value: Any?): Long? = when (value) {
        is Int -> value.toLong()
        is Long -> value
        is Double -> value.takeIf { it % 1.0 == 0.0 }?.toLong()
        is String -> value.trim().toLongOrNull()
        else -> null
    }

    private fun bool(value: Any?): Boolean? = when (value) {
        is Boolean -> value
        is String -> when (value.trim().lowercase()) {
            "true", "on" -> true
            "false", "off" -> false
            else -> null
        }
        else -> null
    }

    companion object {
        const val MIN_INACTIVITY_SECONDS = 5L
        const val MAX_INACTIVITY_SECONDS = 86_400L
        // The settings screen offers up to 99: at 100 the dim screensaver is a black screen
        const val MAX_DIM = 99L

        /** Keys that change the screensaver on view, which has to be put up again to show it. */
        val SCREENSAVER_KEYS = setOf(STATE_SCREENSAVER_MODE, STATE_SCREENSAVER_URL, STATE_PREVENT_SLEEP)
    }
}
