package im.angry.openeuicc.util

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.fragment.app.Fragment
import im.angry.openeuicc.OpenEuiccApplication
import im.angry.openeuicc.automation.ProfileEvents
import im.angry.openeuicc.common.R
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.security.SecureRandom
import java.util.Base64

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "prefs")

val Context.preferenceRepository: PreferenceRepository
    get() = (applicationContext as OpenEuiccApplication).appContainer.preferenceRepository

val Context.profileEvents: ProfileEvents
    get() = (applicationContext as OpenEuiccApplication).appContainer.profileEvents

val Context.profileStore: ProfileStore
    get() = (applicationContext as OpenEuiccApplication).appContainer.profileStore

val Fragment.preferenceRepository: PreferenceRepository
    get() = requireContext().preferenceRepository

internal object PreferenceKeys {
    // ---- Profile Notifications ----
    val NOTIFICATION_DOWNLOAD = booleanPreferencesKey("notification_download")
    val NOTIFICATION_DELETE = booleanPreferencesKey("notification_delete")
    val NOTIFICATION_SWITCH = booleanPreferencesKey("notification_switch")

    // ---- Advanced ----
    val DISABLE_SAFEGUARD_REMOVABLE_ESIM = booleanPreferencesKey("disable_safeguard_removable_esim")
    val VERBOSE_LOGGING = booleanPreferencesKey("verbose_logging")
    val FORCE_TPDU_MODE = booleanPreferencesKey("force_tpdu_mode")

    // ---- Developer Options ----
    val DEVELOPER_OPTIONS_ENABLED = booleanPreferencesKey("developer_options_enabled")
    val REFRESH_AFTER_SWITCH = booleanPreferencesKey("refresh_after_switch")
    val UNFILTERED_PROFILE_LIST = booleanPreferencesKey("unfiltered_profile_list")
    val IGNORE_TLS_CERTIFICATE = booleanPreferencesKey("ignore_tls_certificate")
    val ISDR_AID_LIST = stringPreferencesKey("isdr_aid_list")
    val ES10X_MSS = intPreferencesKey("es10x_mss")
    val HTTP_PROXY = stringPreferencesKey("http_proxy")

    // ---- Server ----
    val SERVER_URL = stringPreferencesKey("server_url")
    val SERVER_API_KEY = stringPreferencesKey("server_api_key")

    // ---- Automation ----
    val AUTOMATION_ENABLED = booleanPreferencesKey("automation_enabled")
    val AUTOMATION_HEADLESS_DELETE = booleanPreferencesKey("automation_headless_delete")
    val AUTOMATION_REPLACE_CONFIRM = booleanPreferencesKey("automation_replace_confirm")
    val AUTOMATION_ALLOWED_PACKAGES = stringPreferencesKey("automation_allowed_packages")
    val AUTOMATION_TOKEN = stringPreferencesKey("automation_token")
}

const val EUICC_DEFAULT_ISDR_AID = "A0000005591010FFFFFFFF8900000100"

internal object PreferenceConstants {
    val DEFAULT_AID_LIST = """
        # One AID per line. Comment lines start with #.
        # Refs: <https://euicc-manual.osmocom.org/docs/lpa/applet-id-oem/>

        # eUICC standard
        # Even if this AID is deleted here, it will still be attempted as the last resort.
        $EUICC_DEFAULT_ISDR_AID

        # eSIM.me
        A0000005591010000000008900000300

        # 5ber.eSIM
        A0000005591010FFFFFFFF8900050500

        # Xesim
        A0000005591010FFFFFFFF8900000177

        # LinksField
        A000000559104C696E6B736669656C64

        # ESTKme SE0
        # For multi-SE eSTK.me products, this will always be attempted even if removed from the list
        ${ESTKme.ESTK_SE0_AID.encodeHex()}

        # ESTKme SE1
        # For multi-SE eSTK.me products, this will always be attempted even if removed from the list
        ${ESTKme.ESTK_SE1_AID.encodeHex()}

        # ESTKme AUX (deprecated, use SE0 instead)
        A06573746B6D65FFFFFFFF4953442D52
    """.trimIndent()
}

fun defaultEs10xMss(context: Context): Int =
    context.resources.getInteger(R.integer.config_es10x_mss_default)

open class PreferenceRepository(private val context: Context) {
    // Expose flows so that we can also handle default values
    // ---- Profile Notifications ----
    val notificationDownloadFlow = bindFlow(PreferenceKeys.NOTIFICATION_DOWNLOAD, true)
    val notificationDeleteFlow = bindFlow(PreferenceKeys.NOTIFICATION_DELETE, true)
    val notificationSwitchFlow = bindFlow(PreferenceKeys.NOTIFICATION_SWITCH, false)

    // ---- Advanced ----
    val disableSafeguardFlow = bindFlow(PreferenceKeys.DISABLE_SAFEGUARD_REMOVABLE_ESIM, false)
    val verboseLoggingFlow = bindFlow(PreferenceKeys.VERBOSE_LOGGING, false)
    val forceTpduModeFlow = bindFlow(PreferenceKeys.FORCE_TPDU_MODE, false)

    // ---- Developer Options ----
    val refreshAfterSwitchFlow = bindFlow(PreferenceKeys.REFRESH_AFTER_SWITCH, true)
    val developerOptionsEnabledFlow = bindFlow(PreferenceKeys.DEVELOPER_OPTIONS_ENABLED, false)
    val unfilteredProfileListFlow = bindFlow(PreferenceKeys.UNFILTERED_PROFILE_LIST, false)
    val ignoreTLSCertificateFlow = bindFlow(PreferenceKeys.IGNORE_TLS_CERTIFICATE, false)
    val isdrAidListFlow = bindFlow(
        PreferenceKeys.ISDR_AID_LIST,
        PreferenceConstants.DEFAULT_AID_LIST,
        { Base64.getEncoder().encodeToString(it.encodeToByteArray()) },
        { Base64.getDecoder().decode(it).decodeToString() })
    val es10xMssFlow = bindFlow(PreferenceKeys.ES10X_MSS, defaultEs10xMss(context))
    val httpProxyFlow = bindFlow(PreferenceKeys.HTTP_PROXY, "")

    // ---- Server ----
    val serverUrlFlow = bindFlow(PreferenceKeys.SERVER_URL, "")
    val serverApiKeyFlow = bindFlow(PreferenceKeys.SERVER_API_KEY, "")

    // ---- Automation ----
    val automationEnabledFlow = bindFlow(PreferenceKeys.AUTOMATION_ENABLED, false)
    val automationReplaceConfirmFlow = bindFlow(PreferenceKeys.AUTOMATION_REPLACE_CONFIRM, false)
    val automationHeadlessDeleteFlow = bindFlow(PreferenceKeys.AUTOMATION_HEADLESS_DELETE, false)

    // One package name per line. Only these apps get to see phone numbers and ICCIDs.
    val automationAllowedPackagesFlow = bindFlow(PreferenceKeys.AUTOMATION_ALLOWED_PACKAGES, "")
    private val automationTokenFlow = bindFlow(PreferenceKeys.AUTOMATION_TOKEN, "")

    suspend fun automationAllowedPackages(): List<String> =
        automationAllowedPackagesFlow.first().split(Regex("[\\s,;]+")).filter(String::isNotEmpty)

    suspend fun allowAutomationPackage(packageName: String) {
        val packages = automationAllowedPackages()
        if (packageName !in packages) {
            automationAllowedPackagesFlow.updatePreference((packages + packageName).joinToString("\n"))
        }
    }

    /** Proves that a command was set up on this phone through our own screens. */
    suspend fun automationToken(): String =
        automationTokenFlow.first().ifEmpty { resetAutomationToken() }

    suspend fun resetAutomationToken(): String {
        val bytes = ByteArray(24).also(SecureRandom()::nextBytes)
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        automationTokenFlow.updatePreference(token)
        return token
    }

    protected fun <T> bindFlow(
        key: Preferences.Key<T>,
        defaultValue: T,
        encoder: (T) -> T = { it },
        decoder: (T) -> T = { it }
    ): PreferenceFlowWrapper<T> =
        PreferenceFlowWrapper(context, key, defaultValue, encoder, decoder)
}

class PreferenceFlowWrapper<T> private constructor(
    private val context: Context,
    private val key: Preferences.Key<T>,
    inner: Flow<T>,
    private val encoder: (T) -> T,
) : Flow<T> by inner {
    internal constructor(
        context: Context,
        key: Preferences.Key<T>,
        defaultValue: T,
        encoder: (T) -> T,
        decoder: (T) -> T
    ) : this(
        context,
        key,
        context.dataStore.data.map { it[key]?.let(decoder) ?: defaultValue },
        encoder
    )

    suspend fun updatePreference(value: T) {
        context.dataStore.edit { it[key] = encoder(value) }
    }

    suspend fun removePreference() {
        context.dataStore.edit { it.remove(key) }
    }
}
