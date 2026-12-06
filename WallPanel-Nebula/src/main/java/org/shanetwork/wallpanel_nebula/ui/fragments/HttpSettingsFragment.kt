/*
 * Copyright (c) 2022 WallPanel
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

package org.shanetwork.wallpanel_nebula.ui.fragments

import android.Manifest
import android.content.Context
import android.content.Context.WIFI_SERVICE
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import androidx.preference.SwitchPreference
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import android.text.InputType
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import org.shanetwork.wallpanel_nebula.R
import org.shanetwork.wallpanel_nebula.ui.activities.SettingsActivity
import dagger.android.support.AndroidSupportInjection
import java.net.Inet4Address
import java.net.InetAddress


class HttpSettingsFragment : BaseSettingsFragment() {

    private var httpRestPreference: SwitchPreference? = null
    private var httpShellPreference: SwitchPreference? = null
    private var httpMjpegPreference: SwitchPreference? = null
    private var httpMjpegStreamsPreference: EditTextPreference? = null
    private var httpPortPreference: EditTextPreference? = null

    private val shellPermissionRequest = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        if (permissions.isNotEmpty() && permissions.values.all { it }) {
            Toast.makeText(requireContext(), R.string.toast_shell_permission_granted, Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(requireContext(), R.string.toast_shell_permission_denied, Toast.LENGTH_LONG).show()
        }
    }


    override fun onAttach(context: Context) {
        AndroidSupportInjection.inject(this)
        super.onAttach(context)
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        addPreferencesFromResource(R.xml.pref_http)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {

        super.onViewCreated(view, savedInstanceState)
        configureSettingsToolbar(R.string.title_http_settings, R.id.settings_action, R.menu.menu_help) {
            if (it.itemId == R.id.action_help) {
                showSupport()
                true
            } else {
                false
            }
        }

        httpRestPreference = findPreference<SwitchPreference>(getString(R.string.key_setting_http_restenabled)) as SwitchPreference
        httpShellPreference = findPreference<SwitchPreference>(getString(R.string.key_setting_http_shellenabled)) as SwitchPreference
        httpMjpegPreference = findPreference<SwitchPreference>(getString(R.string.key_setting_http_mjpegenabled)) as SwitchPreference
        httpMjpegStreamsPreference = findPreference<EditTextPreference>(getString(R.string.key_setting_http_mjpegmaxstreams)) as EditTextPreference
        httpPortPreference = findPreference<EditTextPreference>(getString(R.string.key_setting_http_port)) as EditTextPreference

        bindPreferenceSummaryToValue(httpRestPreference!!)
        bindPreferenceSummaryToValue(httpShellPreference!!)
        bindPreferenceSummaryToValue(httpMjpegPreference!!)
        bindPreferenceSummaryToValue(httpMjpegStreamsPreference!!)
        findPreference<EditTextPreference>(getString(R.string.key_setting_http_mjpegfps))?.let {
            it.text = configuration.httpMJPEGFps.toString()
            bindPreferenceSummaryToValue(it)
        }
        bindPreferenceSummaryToValue(httpPortPreference!!)

        findPreference<EditTextPreference>(getString(R.string.key_setting_http_token))?.let {
            it.setOnBindEditTextListener { editText ->
                editText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                editText.setSelection(editText.text.length)
            }
        }
        updateTokenSummaries()
    }

    /**
     * Whether a token is set, never the token, and the stream address with the token
     * parameter in it when one is needed.
     */
    private fun updateTokenSummaries() {
        val tokenSet = configuration.httpToken.isNotEmpty()
        findPreference<Preference>(getString(R.string.key_setting_http_token))?.setSummary(
            if (tokenSet) R.string.pref_http_token_summary_on else R.string.pref_http_token_summary_off
        )
        val ip = localIpAddress()
        val description = findPreference<Preference>(getString(R.string.key_setting_directions)) as Preference
        description.summary = getString(
            if (tokenSet) R.string.pref_mjpeg_streaming_description_token else R.string.pref_mjpeg_streaming_description,
            ip, configuration.httpPort.toString()
        )
    }

    private fun localIpAddress(): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val connectivityManager = requireContext()
                .getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return "0.0.0.0"
            val network = connectivityManager.activeNetwork ?: return "0.0.0.0"
            val address = connectivityManager.getLinkProperties(network)
                ?.linkAddresses
                ?.asSequence()
                ?.map { it.address }
                ?.filterIsInstance<Inet4Address>()
                ?.firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
                ?.hostAddress
            return address ?: "0.0.0.0"
        }
        return legacyLocalIpAddress()
    }

    @Suppress("DEPRECATION")
    private fun legacyLocalIpAddress(): String {
        val ipAddress = (requireContext().applicationContext.getSystemService(WIFI_SERVICE) as WifiManager)
            .connectionInfo.ipAddress
        if (ipAddress == 0) {
            return "0.0.0.0"
        }
        return InetAddress.getByAddress(
            byteArrayOf(
                (ipAddress and 0xff).toByte(),
                (ipAddress shr 8 and 0xff).toByte(),
                (ipAddress shr 16 and 0xff).toByte(),
                (ipAddress shr 24 and 0xff).toByte()
            )
        ).hostAddress ?: "0.0.0.0"
    }

    /**
     * Shell commands run as the application's own unprivileged user, so they only reach shared
     * storage if the application itself holds the storage permissions. That is only meaningful
     * on API 23 through 28: below that the permissions are granted at install time, and from
     * API 29 scoped storage applies to this application, so requesting them would gain nothing.
     */
    private fun requestShellPermissions() {
        if (Build.VERSION.SDK_INT in Build.VERSION_CODES.M..Build.VERSION_CODES.P && !configuration.shellPermissionsShown) {
            if (PackageManager.PERMISSION_DENIED == ContextCompat.checkSelfPermission(requireActivity(), Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    || PackageManager.PERMISSION_DENIED == ContextCompat.checkSelfPermission(requireActivity(), Manifest.permission.READ_EXTERNAL_STORAGE)) {
                configuration.shellPermissionsShown = true
                shellPermissionRequest.launch(
                    arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE)
                )
            }
        } else {
            configuration.shellPermissionsShown = true
        }
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        when (key) {
            getString(R.string.key_setting_http_token), getString(R.string.key_setting_http_port) -> {
                updateTokenSummaries()
            }
            getString(R.string.key_setting_http_shellenabled) -> {
                if (httpShellPreference?.isChecked == true) {
                    requestShellPermissions()
                }
            }
        }
    }

}