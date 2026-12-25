package im.angry.openeuicc.ui

import android.app.Dialog
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout
import im.angry.openeuicc.automation.AutomationCommand
import im.angry.openeuicc.automation.AutomationService
import im.angry.openeuicc.automation.ServerClient
import im.angry.openeuicc.common.R
import kotlinx.coroutines.launch

/** Asks for the code of the eSIM that is to take the place of the active one. */
class ProfileReplaceFragment : DialogFragment() {
    companion object {
        const val TAG = "ProfileReplaceFragment"
    }

    private lateinit var input: TextInputLayout

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val builder = MaterialAlertDialogBuilder(requireContext())
        input = LayoutInflater.from(builder.context)
            .inflate(R.layout.dialog_text_input, null)
            .requireViewById(R.id.dialog_input)
        input.hint = getString(R.string.detail_activation_code)
        input.editText!!.doAfterTextChanged { input.error = null }
        return builder
            .setTitle(R.string.detail_replace)
            .setMessage(R.string.replace_message)
            .setView(input.parent as View)
            // Set listener to null to prevent auto closing
            .setPositiveButton(R.string.replace_start, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
    }

    override fun onResume() {
        super.onResume()
        (requireDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { start() }
    }

    private fun start() {
        val command = AutomationCommand(
            AutomationCommand.Action.REPLACE, code = input.editText!!.text.toString().trim()
        )
        lifecycleScope.launch {
            input.error = when {
                command.missingExtra != null -> getString(R.string.detail_activation_code_invalid)
                command.code.isEmpty() && !ServerClient(requireContext()).isConfigured() ->
                    getString(R.string.replace_code_required)

                else -> null
            }
            if (input.error != null) return@launch
            AutomationService.startByUser(requireContext(), command)
            Toast.makeText(requireContext(), R.string.replace_started, Toast.LENGTH_LONG).show()
            // Back to the list, which updates itself when this is through
            requireActivity().finish()
        }
    }
}
