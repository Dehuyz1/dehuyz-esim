package im.angry.openeuicc.ui

import android.os.Build
import android.view.Menu
import android.view.MenuItem
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import im.angry.openeuicc.R
import im.angry.openeuicc.util.*

class PrivilegedMainActivity : MainActivity() {
    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        super.onCreateOptionsMenu(menu)
        menuInflater.inflate(R.menu.activity_main_privileged, menu)

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            menu.findItem(R.id.slot_mapping).isVisible = false
        }

        menu.findItem(R.id.dsds).apply {
            isVisible = tm.supportsDSDS
            isChecked = tm.dsdsEnabled
        }

        return true
    }

    internal fun showSlotMappingFragment() =
        SlotMappingFragment().show(supportFragmentManager, SlotMappingFragment.TAG)

    private fun confirmDsds(enable: Boolean) = MaterialAlertDialogBuilder(this)
        .setTitle(if (enable) R.string.dsds_confirm_enable_title else R.string.dsds_confirm_disable_title)
        .setMessage(if (enable) R.string.dsds_confirm_message else R.string.dsds_confirm_disable_message)
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(if (enable) R.string.dsds_confirm_enable else R.string.dsds_confirm_disable) { _, _ ->
            tm.setDsdsEnabled(euiccChannelManager, enable)
            Toast.makeText(this, R.string.toast_dsds_switched, Toast.LENGTH_LONG).show()
            finish()
        }
        .show()

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        R.id.dsds -> {
            confirmDsds(!item.isChecked)
            true
        }

        R.id.slot_mapping -> {
            showSlotMappingFragment()
            true
        }

        else -> super.onOptionsItemSelected(item)
    }
}
