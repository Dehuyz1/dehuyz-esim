package im.angry.openeuicc.ui

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.MenuItem
import androidx.activity.enableEdgeToEdge
import im.angry.openeuicc.common.R
import im.angry.openeuicc.core.EuiccChannel
import im.angry.openeuicc.util.*

class ProfileDetailActivity : BaseEuiccAccessActivity(), OpenEuiccContextMarker {
    companion object {
        fun newIntent(
            context: Context, slotId: Int, portId: Int, seId: EuiccChannel.SecureElementId,
            iccid: String, position: Int
        ) = Intent(context, ProfileDetailActivity::class.java)
            .putExtra("slotId", slotId)
            .putExtra("portId", portId)
            .putExtra("seId", seId)
            .putExtra("iccid", iccid)
            .putExtra("position", position)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_profile_detail)
        setSupportActionBar(requireViewById(R.id.toolbar))
        supportActionBar!!.setDisplayHomeAsUpEnabled(true)
        setupRootViewSystemBarInsets(
            window.decorView.rootView,
            arrayOf(this::activityToolbarInsetHandler, mainViewPaddingInsetHandler(requireViewById(R.id.profile_detail_container))),
            withIme = true
        )

        if (savedInstanceState != null) return // the fragment manager restores the fragment
        val seId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra("seId", EuiccChannel.SecureElementId::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra("seId")
        } ?: EuiccChannel.SecureElementId.DEFAULT
        val fragment = ProfileDetailFragment.newInstance(
            intent.getIntExtra("slotId", 0), intent.getIntExtra("portId", 0), seId,
            intent.getStringExtra("iccid")!!, intent.getIntExtra("position", 0)
        )
        supportFragmentManager.beginTransaction()
            .replace(R.id.profile_detail_container, fragment)
            .commit()
    }

    override fun onInit() {}

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        android.R.id.home -> {
            finish()
            true
        }

        else -> super.onOptionsItemSelected(item)
    }
}
