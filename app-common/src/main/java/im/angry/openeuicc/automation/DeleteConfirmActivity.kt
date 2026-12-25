package im.angry.openeuicc.automation

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import im.angry.openeuicc.common.R
import im.angry.openeuicc.util.*

/**
 * Macros may only ask for a profile to be deleted; a person has to agree here. Exported, so any app
 * can bring this up, but nothing happens (and nothing is told to that app) without the tap.
 */
class DeleteConfirmActivity : AppCompatActivity() {
    companion object {
        fun newIntent(context: Context, iccid: String) =
            Intent(context, DeleteConfirmActivity::class.java)
                .putExtra(AutomationCommand.EXTRA_ICCID, iccid)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val iccid = intent.safeExtras()?.getString(AutomationCommand.EXTRA_ICCID)
        val card = profileStore.snapshot
        val profile = card.profiles.find { it.iccid == iccid }

        val refusal = when {
            profile == null -> R.string.delete_confirm_not_found
            profile.isActive || card.profiles.size < 2 -> R.string.delete_confirm_active
            else -> null
        }
        val builder = MaterialAlertDialogBuilder(this).setOnDismissListener { finish() }
        if (refusal != null) {
            builder.setTitle(R.string.delete_confirm_refused_title)
                .setMessage(refusal)
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }

        val number = profileStore.metadata(profile!!.iccid).msisdn.ifEmpty { getString(R.string.number_not_recorded) }
        val dialog = builder.setTitle(getString(R.string.delete_confirm_title, profile.name))
            .setMessage(getString(R.string.delete_confirm_message, profile.provider, number, profile.iccid))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.profile_delete) { _, _ ->
                // The engine checks again against the card itself
                AutomationService.startByUser(
                    this, AutomationCommand(AutomationCommand.Action.DELETE, target = profile.iccid)
                )
            }
            .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).apply {
            // Another app must not be able to trick the user into tapping this through an overlay
            filterTouchesWhenObscured = true
            setTextColor(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorError))
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.setHideOverlayWindows(true)
            dialog.window?.setHideOverlayWindows(true)
        }
    }
}
