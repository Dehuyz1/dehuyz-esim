package im.angry.openeuicc.util

import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import im.angry.openeuicc.common.R
import im.angry.openeuicc.service.EuiccChannelManagerService
import im.angry.openeuicc.service.EuiccChannelManagerService.Companion.waitDone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext

/**
 * Enable or disable a profile and tell the user about anything that went wrong. Returns false if the
 * card may be gone, in which case the calling fragment must not touch it anymore.
 */
suspend fun <T> T.enableOrDisableProfile(iccid: String, enable: Boolean): Boolean
    where T : Fragment, T : EuiccChannelFragmentMarker {
    ensureEuiccChannelManager()
    euiccChannelManagerService.waitForForegroundTask()

    val err = euiccChannelManagerService
        .launchProfileSwitchTask(
            slotId, portId, seId, iccid, enable,
            reconnectTimeoutMillis = 30 * 1000
        )
        .stateFlow.waitDone()

    return withContext(Dispatchers.Main) {
        when (err) {
            null -> true
            is EuiccChannelManagerService.SwitchingProfilesRefreshException -> {
                // This is only really fatal for internal eSIMs
                if (!isUsb) showFatalSwitchError(getString(R.string.profile_switch_did_not_refresh))
                true
            }

            is TimeoutCancellationException -> {
                // Timed out waiting for SIM to come back online, we can no longer assume that the LPA is still valid
                showFatalSwitchError(appContainer.customizableTextProvider.profileSwitchingTimeoutMessage)
                false
            }

            else -> {
                Toast.makeText(context, R.string.toast_profile_enable_failed, Toast.LENGTH_LONG).show()
                true
            }
        }
    }
}

private fun Fragment.showFatalSwitchError(message: String) {
    AlertDialog.Builder(requireContext(), R.style.AlertDialogTheme)
        .setMessage(message)
        .setPositiveButton(android.R.string.ok) { _, _ -> requireActivity().finish() }
        .setOnDismissListener { _ -> requireActivity().finish() }
        .show()
}

fun Fragment.copyToClipboard(label: String, text: CharSequence, toastResId: Int) {
    val clipboard = requireContext().getSystemService(android.content.ClipboardManager::class.java)!!
    clipboard.setPrimaryClip(android.content.ClipData.newPlainText(label, text))
    // Newer versions of Android show their own confirmation
    if (android.os.Build.VERSION.SDK_INT <= android.os.Build.VERSION_CODES.S_V2) {
        Toast.makeText(requireContext(), toastResId, Toast.LENGTH_SHORT).show()
    }
}
