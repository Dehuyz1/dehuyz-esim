package im.angry.openeuicc.ui

import android.app.Dialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout
import im.angry.openeuicc.common.R
import im.angry.openeuicc.core.EuiccChannel
import im.angry.openeuicc.service.EuiccChannelManagerService.Companion.waitDone
import im.angry.openeuicc.util.*
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch

class ProfileDeleteFragment : DialogFragment(), EuiccChannelFragmentMarker {
    companion object {
        const val TAG = "ProfileDeleteFragment"
        private const val FIELD_ICCID = "iccid"
        private const val FIELD_NAME = "name"

        fun newInstance(slotId: Int, portId: Int, seId: EuiccChannel.SecureElementId, iccid: String, name: String) =
            newInstanceEuicc(ProfileDeleteFragment::class.java, slotId, portId, seId) {
                putString(FIELD_ICCID, iccid)
                putString(FIELD_NAME, name)
            }
    }

    private val iccid by lazy {
        requireArguments().getString(FIELD_ICCID)!!
    }

    private val name by lazy {
        requireArguments().getString(FIELD_NAME)!!
    }

    private lateinit var input: TextInputLayout

    private val inputMatchesName: Boolean
        get() = input.editText!!.text.toString().trim() == name.trim()

    private var deleting = false

    private val alertDialog: AlertDialog
        get() = requireDialog() as AlertDialog

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val builder = MaterialAlertDialogBuilder(requireContext())
        input = LayoutInflater.from(builder.context)
            .inflate(R.layout.dialog_text_input, null)
            .requireViewById(R.id.dialog_input)
        input.hint = getString(R.string.profile_delete_name_hint)
        input.helperText = getString(R.string.profile_delete_confirm_input, name)
        input.editText!!.doAfterTextChanged { input.error = null }
        return builder
            .setTitle(getString(R.string.delete_confirm_title, name))
            .setMessage(getString(R.string.profile_delete_confirm, name))
            .setView(input.parent as View)
            // Set listener to null to prevent auto closing
            .setPositiveButton(R.string.profile_delete, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
    }

    override fun onResume() {
        super.onResume()
        alertDialog.getButton(AlertDialog.BUTTON_POSITIVE).apply {
            setTextColor(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorError))
            setOnClickListener {
                if (!deleting) delete()
            }
        }
        alertDialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
            if (!deleting) dismiss()
        }
    }

    private fun delete() {
        if (!inputMatchesName) {
            input.error = getString(R.string.toast_profile_delete_confirm_text_mismatched)
            return
        }
        deleting = true
        alertDialog.setCanceledOnTouchOutside(false)
        alertDialog.setCancelable(false)
        alertDialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
        alertDialog.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled = false

        requireParentFragment().lifecycleScope.launch {
            ensureEuiccChannelManager()
            euiccChannelManagerService.waitForForegroundTask()
            euiccChannelManagerService.launchProfileDeleteTask(slotId, portId, seId, iccid)
                .stateFlow
                .onStart {
                    parentFragment?.notifyEuiccProfilesChanged()
                    runCatching(::dismiss)
                }
                .waitDone()
        }
    }
}
