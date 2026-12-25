package im.angry.openeuicc.ui

import android.graphics.Bitmap
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.textfield.TextInputLayout
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeEncoder
import im.angry.openeuicc.common.R
import im.angry.openeuicc.core.EuiccChannel
import im.angry.openeuicc.util.*
import kotlinx.coroutines.launch
import net.typeblog.lpac_jni.LocalProfileInfo

/** Everything known about one profile: what the card says, plus what the user has recorded. */
class ProfileDetailFragment : Fragment(), EuiccProfilesChangedListener, EuiccChannelFragmentMarker {
    companion object {
        private const val TAG = "ProfileDetailFragment"
        private const val FIELD_ICCID = "iccid"
        private const val FIELD_POSITION = "position"

        fun newInstance(
            slotId: Int, portId: Int, seId: EuiccChannel.SecureElementId, iccid: String, position: Int
        ) = newInstanceEuicc(ProfileDetailFragment::class.java, slotId, portId, seId) {
            putString(FIELD_ICCID, iccid)
            putInt(FIELD_POSITION, position)
        }
    }

    private val iccid by lazy { requireArguments().getString(FIELD_ICCID)!! }
    private val store by lazy { requireContext().profileStore }
    private var profile: LocalProfileInfo? = null
    private var iccidRevealed = false

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(R.layout.fragment_profile_detail, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        view.requireViewById<Button>(R.id.detail_enable).setOnClickListener { enable() }
        view.requireViewById<Button>(R.id.detail_rename).setOnClickListener {
            ProfileRenameFragment.newInstance(slotId, portId, seId, iccid, profile!!.displayName)
                .show(childFragmentManager, ProfileRenameFragment.TAG)
        }
        view.requireViewById<Button>(R.id.detail_replace).setOnClickListener {
            ProfileReplaceFragment().show(childFragmentManager, ProfileReplaceFragment.TAG)
        }
        view.requireViewById<Button>(R.id.detail_delete).setOnClickListener {
            ProfileDeleteFragment.newInstance(slotId, portId, seId, iccid, profile!!.displayName)
                .show(childFragmentManager, ProfileDeleteFragment.TAG)
        }

        view.requireViewById<View>(R.id.detail_iccid_reveal).setOnClickListener {
            iccidRevealed = !iccidRevealed
            showIccid()
        }
        view.requireViewById<View>(R.id.detail_iccid_copy).setOnClickListener {
            copyToClipboard("iccid", iccid, R.string.toast_iccid_copied)
        }
        showIccid()

        setBusy(true)
    }

    // After the views got back whatever was typed before a configuration change
    override fun onViewStateRestored(savedInstanceState: Bundle?) {
        super.onViewStateRestored(savedInstanceState)
        val number = bindMetadata(R.id.detail_number, { it.msisdn }) { copy(msisdn = it) }
        bindMetadata(R.id.detail_order_id, { it.orderId }) { copy(orderId = it) }
        bindMetadata(R.id.detail_notes, { it.notes }) { copy(notes = it) }

        fun updateCopyButton() {
            number.isEndIconVisible = store.metadata(iccid).msisdn.isNotEmpty()
        }
        number.setEndIconOnClickListener {
            copyToClipboard("msisdn", store.metadata(iccid).msisdn, R.string.toast_number_copied)
        }
        number.editText!!.doAfterTextChanged { updateCopyButton() }
        updateCopyButton()

        val code = bindMetadata(R.id.detail_activation_code, { it.activationCode }) { copy(activationCode = it) }
        code.editText!!.doAfterTextChanged { updateQrCode(code, showQr = false) }
        requireView().requireViewById<Button>(R.id.detail_show_qr).setOnClickListener {
            val visible = requireView().requireViewById<View>(R.id.detail_qr).isVisible
            updateQrCode(code, showQr = !visible)
        }
        updateQrCode(code, showQr = false)
    }

    override fun onStart() {
        super.onStart()
        refresh()
    }

    override fun onEuiccProfilesChanged() = refresh()

    /** Everything typed is kept right away; there is no save button to forget. */
    private fun bindMetadata(
        id: Int,
        read: (ProfileMetadata) -> String,
        write: ProfileMetadata.(String) -> ProfileMetadata
    ): TextInputLayout = requireView().requireViewById<TextInputLayout>(id).apply {
        editText!!.setText(read(store.metadata(iccid)))
        editText!!.doAfterTextChanged { text ->
            store.updateMetadata(iccid) { it.write(text.toString()) }
        }
    }

    private fun updateQrCode(input: TextInputLayout, showQr: Boolean) {
        val text = input.editText!!.text.toString().trim()
        val valid = runCatching { LPAString.parse(text) }.isSuccess
        input.error = if (text.isEmpty() || valid) null else getString(R.string.detail_activation_code_invalid)

        val visible = showQr && valid
        requireView().requireViewById<Button>(R.id.detail_show_qr).apply {
            isVisible = valid
            setText(if (visible) R.string.detail_hide_qr else R.string.detail_show_qr)
        }
        requireView().requireViewById<ImageView>(R.id.detail_qr).apply {
            isVisible = visible
            setImageBitmap(if (visible) encodeQr(text) else null)
        }
    }

    private fun encodeQr(text: String): Bitmap? = runCatching {
        val size = resources.getDimensionPixelSize(R.dimen.detail_qr_size)
        BarcodeEncoder().encodeBitmap(text, BarcodeFormat.QR_CODE, size, size)
    }.onFailure { Log.w(TAG, "Could not draw QR code", it) }.getOrNull()

    private fun showIccid() {
        val view = requireView()
        view.requireViewById<TextView>(R.id.detail_iccid).text =
            if (iccidRevealed) iccid else "•••• ${iccid.takeLast(4)}"
        view.requireViewById<Button>(R.id.detail_iccid_reveal)
            .setText(if (iccidRevealed) R.string.detail_hide else R.string.detail_reveal)
    }

    private fun setBusy(busy: Boolean) {
        val view = view ?: return
        view.requireViewById<View>(R.id.detail_progress).visibility = if (busy) View.VISIBLE else View.INVISIBLE
        listOf(R.id.detail_enable, R.id.detail_rename, R.id.detail_replace, R.id.detail_delete).forEach {
            view.requireViewById<View>(it).isEnabled = !busy
        }
    }

    private fun refresh() {
        setBusy(true)
        lifecycleScope.launch {
            ensureEuiccChannelManager()
            euiccChannelManagerService.waitForForegroundTask()
            val found = try {
                withEuiccChannel { channel -> channel.lpa.profiles.find { it.iccid == iccid } }
            } catch (e: Exception) {
                Log.w(TAG, "Could not read the card", e)
                null
            }
            // Deleted, or the card is gone: the list is the place to find out more
            if (found == null) return@launch requireActivity().finish()
            profile = found
            show(found)
            setBusy(false)
        }
    }

    private fun show(profile: LocalProfileInfo) {
        val view = view ?: return
        fun text(id: Int, value: CharSequence) {
            view.requireViewById<TextView>(id).text = value
        }
        requireActivity().title = profile.displayName
        text(R.id.detail_provider, profile.providerName.ifEmpty { getString(R.string.euicc_info_unknown) })
        text(R.id.detail_original_name, profile.name)
        text(R.id.detail_position, "#${requireArguments().getInt(FIELD_POSITION)}")
        text(R.id.detail_class, getString(profile.profileClass.label))

        view.requireViewById<View>(R.id.detail_active).isVisible = profile.isEnabled
        view.requireViewById<View>(R.id.detail_enable).isVisible = !profile.isEnabled
        view.requireViewById<View>(R.id.detail_delete).isVisible = !profile.isEnabled
        view.requireViewById<View>(R.id.detail_replace).isVisible = profile.isEnabled && !isUsb
        view.requireViewById<View>(R.id.detail_delete_note).isVisible = profile.isEnabled
    }

    private fun enable() {
        setBusy(true)
        lifecycleScope.launch {
            if (enableOrDisableProfile(iccid, true)) refresh()
        }
    }
}
