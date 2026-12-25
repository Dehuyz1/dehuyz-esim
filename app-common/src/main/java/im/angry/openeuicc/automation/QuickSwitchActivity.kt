package im.angry.openeuicc.automation

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import im.angry.openeuicc.common.R
import im.angry.openeuicc.util.*

/** The picker behind the Quick Settings tile. With an ICCID (app shortcuts) it switches right away. */
class QuickSwitchActivity : AppCompatActivity() {
    companion object {
        fun newIntent(context: Context, iccid: String) =
            Intent(context, QuickSwitchActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .putExtra(AutomationCommand.EXTRA_ICCID, iccid)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val iccid = intent.getStringExtra(AutomationCommand.EXTRA_ICCID)
        if (iccid != null) return switchTo(iccid)

        val profiles = profileStore.snapshot.profiles
        if (profiles.isEmpty()) {
            Toast.makeText(this, R.string.quick_switch_empty, Toast.LENGTH_LONG).show()
            return finish()
        }
        val labels = profiles.map {
            val detail = profileStore.metadata(it.iccid).msisdn.ifEmpty { it.provider }
            if (detail == it.name) it.name else "${it.name}\n$detail"
        }.toTypedArray<CharSequence>()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.quick_switch_title)
            .setSingleChoiceItems(labels, profiles.indexOfFirst { it.isActive }) { dialog, index ->
                dialog.dismiss()
                if (!profiles[index].isActive) switchTo(profiles[index].iccid)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener { finish() }
            .show()
    }

    private fun switchTo(iccid: String) {
        AutomationService.startByUser(
            this, AutomationCommand(AutomationCommand.Action.SWITCH, target = iccid)
        )
        Toast.makeText(this, R.string.quick_switch_started, Toast.LENGTH_SHORT).show()
        finish()
    }
}
