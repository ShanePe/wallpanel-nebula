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

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RemoteConfigNewSettingsTest {

    private lateinit var context: Context
    private lateinit var preferences: SharedPreferences
    private lateinit var configuration: Configuration
    private lateinit var remoteConfig: RemoteConfig

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        preferences = PreferenceManager.getDefaultSharedPreferences(context)
        preferences.edit().clear().commit()
        configuration = Configuration(context, preferences)
        remoteConfig = RemoteConfig(configuration)
    }

    private fun apply(json: String) = remoteConfig.apply(JSONObject(json))

    @Test
    fun `appDisableNotifications setting can be applied and exported`() {
        assertFalse(configuration.appDisableNotifications)

        val applied = apply("""{"appDisableNotifications": true}""")
        assertEquals(setOf("appDisableNotifications"), applied)
        assertTrue(configuration.appDisableNotifications)

        val exported = remoteConfig.exportAll()
        assertTrue(exported.getBoolean("appDisableNotifications"))

        apply("""{"appDisableNotifications": false}""")
        assertFalse(configuration.appDisableNotifications)
    }

    @Test
    fun `exportAll includes comprehensive settings`() {
        val exported = remoteConfig.exportAll()
        assertTrue(exported.has("appLaunchUrl"))
        assertTrue(exported.has("cameraEnabled"))
        assertTrue(exported.has("httpPort"))
        assertTrue(exported.has("mqttBaseTopic"))
        assertTrue(exported.has("sensorsEnabled"))
        assertTrue(exported.has("browserSwipeNavigation"))
        assertTrue(exported.has("appDisableNotifications"))
    }
}
