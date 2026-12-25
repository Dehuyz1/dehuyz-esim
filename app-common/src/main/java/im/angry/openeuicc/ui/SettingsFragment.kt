package im.angry.openeuicc.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreferenceCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import im.angry.openeuicc.common.R
import im.angry.openeuicc.util.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

open class SettingsFragment : PreferenceFragmentCompat(), OpenEuiccContextMarker {
    private lateinit var developerPref: PreferenceCategory

    // Hidden developer options switch
    private var numClicks = 0
    private var lastClickTimestamp = -1L
    private var lastToast: Toast? = null

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.pref_settings, rootKey)

        developerPref = requirePreference("pref_developer")

        // Show / hide developer preference based on whether it is enabled
        lifecycleScope.launch {
            preferenceRepository.developerOptionsEnabledFlow
                .onEach(developerPref::setVisible)
                .collect()
        }

        requirePreference<Preference>("pref_info_app_version").apply {
            summary = requireContext().selfAppVersion

            // Enable developer options when this is clicked for 7 times
            setOnPreferenceClickListener(::onAppVersionClicked)
        }

        requirePreference<Preference>("pref_advanced_language").apply {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return@apply
            val uri = Uri.fromParts("package", requireContext().packageName, null)
            intent = Intent(Settings.ACTION_APP_LOCALE_SETTINGS, uri)
            isVisible = intent!!.resolveActivity(requireContext().packageManager) != null
        }

        requirePreference<Preference>("pref_advanced_logs").apply {
            intent = Intent(requireContext(), LogsActivity::class.java)
        }

        requirePreference<SwitchPreferenceCompat>("pref_notifications_download")
            .bindBooleanFlow(preferenceRepository.notificationDownloadFlow)

        requirePreference<SwitchPreferenceCompat>("pref_notifications_delete")
            .bindBooleanFlow(preferenceRepository.notificationDeleteFlow)

        requirePreference<SwitchPreferenceCompat>("pref_notifications_switch")
            .bindBooleanFlow(preferenceRepository.notificationSwitchFlow)

        requirePreference<SwitchPreferenceCompat>("pref_advanced_disable_safeguard_removable_esim")
            .bindBooleanFlow(preferenceRepository.disableSafeguardFlow)

        requirePreference<SwitchPreferenceCompat>("pref_advanced_verbose_logging")
            .bindBooleanFlow(preferenceRepository.verboseLoggingFlow)

        requirePreference<SwitchPreferenceCompat>("pref_advanced_force_tpdu_mode")
            .bindBooleanFlow(preferenceRepository.forceTpduModeFlow)

        requirePreference<EditTextPreference>("pref_advanced_http_proxy")
            .bindStringFlow(preferenceRepository.httpProxyFlow)

        setUpServerAndAutomation()

        requirePreference<SwitchPreferenceCompat>("pref_developer_unfiltered_profile_list")
            .bindBooleanFlow(preferenceRepository.unfilteredProfileListFlow)

        requirePreference<SwitchPreferenceCompat>("pref_developer_ignore_tls_certificate")
            .bindBooleanFlow(preferenceRepository.ignoreTLSCertificateFlow)

        requirePreference<SwitchPreferenceCompat>("pref_developer_refresh_after_switch")
            .bindBooleanFlow(preferenceRepository.refreshAfterSwitchFlow)

        requirePreference<ListPreference>("pref_developer_es10x_mss")
            .bindIntFlow(preferenceRepository.es10xMssFlow, defaultEs10xMss(requireContext()))

        requirePreference<Preference>("pref_developer_isdr_aid_list").apply {
            intent = Intent(requireContext(), IsdrAidListActivity::class.java)
        }

        requirePreference<Preference>("pref_info_website").apply {
            val uri = appContainer.customizableTextProvider.websiteUri ?: return@apply
            isVisible = true
            summary = uri.buildUpon().clearQuery().build().toString()
            intent = Intent(/* action = */ Intent.ACTION_VIEW, uri)
        }
    }

    private fun setUpServerAndAutomation() {
        requirePreference<EditTextPreference>("pref_server_url").apply {
            setOnBindEditTextListener {
                it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            }
            bindStringFlow(preferenceRepository.serverUrlFlow) {
                it.ifEmpty { getString(R.string.pref_server_not_set) }
            }
            // The API key would travel in the clear otherwise. localhost is fine for trying things out.
            val save = onPreferenceChangeListener!!
            setOnPreferenceChangeListener { pref, newValue ->
                val url = (newValue as String).trim().toUri().normalizeScheme()
                val local = url.scheme == "http" && url.host in listOf("localhost", "127.0.0.1")
                val valid = newValue.isBlank() || url.scheme == "https" && !url.host.isNullOrEmpty() || local
                if (!valid) {
                    Toast.makeText(requireContext(), R.string.pref_server_url_invalid, Toast.LENGTH_LONG).show()
                }
                valid && save.onPreferenceChange(pref, newValue)
            }
        }
        requirePreference<EditTextPreference>("pref_server_api_key").apply {
            setOnBindEditTextListener {
                it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            bindStringFlow(preferenceRepository.serverApiKeyFlow) {
                getString(if (it.isEmpty()) R.string.pref_server_not_set else R.string.pref_server_api_key_set)
            }
        }

        requirePreference<SwitchPreferenceCompat>("pref_automation_enabled")
            .bindBooleanFlow(preferenceRepository.automationEnabledFlow)
        requirePreference<SwitchPreferenceCompat>("pref_automation_headless_delete").apply {
            bindBooleanFlow(preferenceRepository.automationHeadlessDeleteFlow)
            val save = onPreferenceChangeListener!!
            setOnPreferenceChangeListener { pref, newValue ->
                if (newValue == false) return@setOnPreferenceChangeListener save.onPreferenceChange(pref, false)
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.pref_automation_headless_delete)
                    .setMessage(R.string.pref_automation_headless_delete_warning)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.pref_automation_headless_delete_allow) { _, _ ->
                        save.onPreferenceChange(pref, true)
                    }
                    .show()
                false
            }
        }
        requirePreference<SwitchPreferenceCompat>("pref_automation_replace_confirm")
            .bindBooleanFlow(preferenceRepository.automationReplaceConfirmFlow)
        requirePreference<EditTextPreference>("pref_automation_allowed_packages")
            .bindStringFlow(preferenceRepository.automationAllowedPackagesFlow) {
                it.ifEmpty { getString(R.string.pref_automation_allowed_packages_none) }
            }
        requirePreference<Preference>("pref_automation_token").setOnPreferenceClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.pref_automation_token)
                .setMessage(R.string.pref_automation_token_message)
                .setNeutralButton(R.string.pref_automation_token_reset) { _, _ ->
                    lifecycleScope.launch { preferenceRepository.resetAutomationToken() }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.pref_automation_token_copy) { _, _ ->
                    lifecycleScope.launch {
                        copyToClipboard(
                            "token", preferenceRepository.automationToken(), R.string.toast_token_copied
                        )
                    }
                }
                .show()
            true
        }
    }

    protected fun <T : Preference> requirePreference(key: CharSequence) =
        findPreference<T>(key)!!

    override fun onStart() {
        super.onStart()
        setupRootViewSystemBarInsets(requireView(), arrayOf(
            mainViewPaddingInsetHandler(requireView().requireViewById(R.id.recycler_view))
        ))
    }

    @Suppress("UNUSED_PARAMETER")
    private fun onAppVersionClicked(pref: Preference): Boolean {
        if (developerPref.isVisible) return false

        val now = System.currentTimeMillis()
        numClicks = if (now - lastClickTimestamp >= 1000) 1 else numClicks + 1
        lastClickTimestamp = now

        lifecycleScope.launch {
            preferenceRepository.developerOptionsEnabledFlow.updatePreference(numClicks >= 7)
        }

        val toastText = when {
            numClicks == 7 -> getString(R.string.developer_options_enabled)
            numClicks > 1 -> getString(R.string.developer_options_steps, 7 - numClicks)
            else -> return true
        }

        lastToast?.cancel()
        lastToast = Toast.makeText(requireContext(), toastText, Toast.LENGTH_SHORT)
        lastToast!!.show()
        return true
    }

    protected fun SwitchPreferenceCompat.bindBooleanFlow(flow: PreferenceFlowWrapper<Boolean>) {
        lifecycleScope.launch {
            flow.collect(::setChecked)
        }

        setOnPreferenceChangeListener { _, newValue ->
            lifecycleScope.launch {
                flow.updatePreference(newValue as Boolean)
            }
            true
        }
    }

    private fun EditTextPreference.bindStringFlow(
        flow: PreferenceFlowWrapper<String>,
        describe: ((String) -> String)? = null
    ) {
        lifecycleScope.launch {
            flow.collect {
                text = it
                if (describe != null) summary = describe(it)
            }
        }

        setOnPreferenceChangeListener { _, newValue ->
            lifecycleScope.launch {
                flow.updatePreference(newValue as String)
            }
            true
        }
    }

    private fun ListPreference.bindIntFlow(flow: PreferenceFlowWrapper<Int>, defaultValue: Int) {
        lifecycleScope.launch {
            flow.collect { value = it.toString() }
        }

        setOnPreferenceChangeListener { _, newValue ->
            lifecycleScope.launch {
                flow.updatePreference((newValue as String).toIntOrNull() ?: defaultValue)
            }
            true
        }
    }

    protected fun mergePreferenceOverlay(overlayKey: String, targetKey: String) {
        val overlayCat = requirePreference<PreferenceCategory>(overlayKey)
        val targetCat = requirePreference<PreferenceCategory>(targetKey)

        val prefs = buildList {
            for (i in 0..<overlayCat.preferenceCount) {
                add(overlayCat.getPreference(i))
            }
        }

        prefs.forEach {
            overlayCat.removePreference(it)
            targetCat.addPreference(it)
        }

        overlayCat.parent?.removePreference(overlayCat)
    }
}
