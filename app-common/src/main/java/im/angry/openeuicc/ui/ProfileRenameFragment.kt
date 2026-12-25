package im.angry.openeuicc.ui

import android.app.Dialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout
import im.angry.openeuicc.common.R
import im.angry.openeuicc.core.EuiccChannel
import im.angry.openeuicc.service.EuiccChannelManagerService.Companion.waitDone
import im.angry.openeuicc.util.*
import kotlinx.coroutines.launch
import net.typeblog.lpac_jni.LocalProfileAssistant

class ProfileRenameFragment : DialogFragment(), EuiccChannelFragmentMarker {
    companion object {
        private const val FIELD_ICCID = "iccid"
        private const val FIELD_CURRENT_NAME = "currentName"

        const val TAG = "ProfileRenameFragment"

        fun newInstance(
            slotId: Int, portId: Int, seId: EuiccChannel.SecureElementId,
            iccid: String, currentName: String
        ) = newInstanceEuicc(ProfileRenameFragment::class.java, slotId, portId, seId) {
            putString(FIELD_ICCID, iccid)
            putString(FIELD_CURRENT_NAME, currentName)
        }
    }

    private lateinit var input: TextInputLayout

    private val iccid: String by lazy {
        requireArguments().getString(FIELD_ICCID)!!
    }

    private val currentName: String by lazy {
        requireArguments().getString(FIELD_CURRENT_NAME)!!
    }

    private val alertDialog: AlertDialog
        get() = requireDialog() as AlertDialog

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val builder = MaterialAlertDialogBuilder(requireContext())
        input = LayoutInflater.from(builder.context)
            .inflate(R.layout.dialog_text_input, null)
            .requireViewById(R.id.dialog_input)
        input.hint = getString(R.string.profile_rename_new_name)
        input.editText!!.apply {
            setText(currentName)
            setSelectAllOnFocus(true)
            requestFocus()
            doAfterTextChanged { input.error = null }
        }
        return builder
            .setTitle(R.string.profile_rename)
            .setView(input.parent as View)
            // Set listener to null to prevent auto closing
            .setPositiveButton(R.string.plugin_save, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
            .apply {
                setCanceledOnTouchOutside(false)
                window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
            }
    }

    override fun onResume() {
        super.onResume()
        alertDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { rename() }
    }

    private fun setRenaming(renaming: Boolean) {
        alertDialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = !renaming
        alertDialog.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled = !renaming
        input.isEnabled = !renaming
        isCancelable = !renaming
    }

    private fun showError(@StringRes resId: Int) {
        setRenaming(false)
        input.error = getString(resId)
    }

    private fun rename() {
        setRenaming(true)
        val newName = input.editText!!.text.toString().trim()

        lifecycleScope.launch {
            ensureEuiccChannelManager()
            euiccChannelManagerService.waitForForegroundTask()
            val response = euiccChannelManagerService
                .launchProfileRenameTask(slotId, portId, seId, iccid, newName).stateFlow.waitDone()

            when (response) {
                is LocalProfileAssistant.ProfileNameTooLongException ->
                    showError(R.string.profile_rename_too_long)

                is LocalProfileAssistant.ProfileNameIsInvalidUTF8Exception ->
                    showError(R.string.profile_rename_encoding_error)

                is Throwable -> showError(R.string.profile_rename_failure)

                else -> {
                    parentFragment?.notifyEuiccProfilesChanged()
                    runCatching(::dismiss)
                }
            }
        }
    }
}
