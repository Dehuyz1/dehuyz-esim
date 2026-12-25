package im.angry.openeuicc.automation

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import im.angry.openeuicc.common.R
import im.angry.openeuicc.util.*

/** Shows the active profile, and opens a small picker to switch to another one. */
class ProfileTileService : TileService() {
    override fun onStartListening() {
        val active = profileStore.snapshot.active
        qsTile?.apply {
            state = if (active == null) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
            label = active?.name ?: getString(R.string.tile_label)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                subtitle = active?.let { profileStore.metadata(it.iccid).msisdn.ifEmpty { it.provider } }
            }
            updateTile()
        }
    }

    override fun onClick() = unlockAndRun {
        val intent = Intent(this, QuickSwitchActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(
                PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
            )
        } else {
            @SuppressLint("StartActivityAndCollapseDeprecated")
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
