package im.angry.openeuicc.ui.wizard

import android.content.ClipboardManager
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.RecyclerView.ViewHolder
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import im.angry.openeuicc.automation.AutomationException
import im.angry.openeuicc.automation.ServerClient
import im.angry.openeuicc.common.R
import im.angry.openeuicc.ui.SettingsActivity
import im.angry.openeuicc.util.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DownloadWizardMethodSelectFragment : DownloadWizardActivity.DownloadWizardStepFragment() {
    data class DownloadMethod(
        val iconRes: Int,
        val titleRes: Int,
        val onClick: () -> Unit
    )

    // TODO: Maybe we should find a better barcode scanner (or an external one?)
    private val barcodeScannerLauncher = registerForActivityResult(ScanContract()) { result ->
        result.contents?.let { content ->
            processLpaString(content)
        }
    }

    private val gallerySelectorLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { result ->
            if (result == null) return@registerForActivityResult

            lifecycleScope.launch {
                val decoded = withContext(Dispatchers.IO) {
                    runCatching {
                        requireContext().contentResolver.openInputStream(result)?.use { input ->
                            BitmapFactory.decodeStream(input).use(::decodeQrFromBitmap)
                        }
                    }
                }
                decoded.getOrNull()?.let(::processLpaString)
            }
        }

    val downloadMethods = arrayOf(
        DownloadMethod(R.drawable.ic_cloud_download, R.string.download_wizard_method_server) {
            requestFromServer()
        },
        DownloadMethod(R.drawable.ic_scan_black, R.string.download_wizard_method_qr_code) {
            barcodeScannerLauncher.launch(ScanOptions().apply {
                setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                setOrientationLocked(false)
            })
        },
        DownloadMethod(R.drawable.ic_gallery_black, R.string.download_wizard_method_gallery) {
            gallerySelectorLauncher.launch("image/*")
        },
        DownloadMethod(R.drawable.ic_paste_go, R.string.download_wizard_method_clipboard) {
            handleLoadFromClipboard()
        },
        DownloadMethod(R.drawable.ic_edit, R.string.download_wizard_method_manual) {
            gotoNextFragment(DownloadWizardDetailsFragment())
        }
    )

    override val hasNext: Boolean
        get() = false
    override val hasPrev: Boolean
        get() = true

    override fun createNextFragment(): DownloadWizardActivity.DownloadWizardStepFragment? =
        null

    override fun createPrevFragment(): DownloadWizardActivity.DownloadWizardStepFragment =
        DownloadWizardSlotSelectFragment()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(R.layout.fragment_download_method_select, container, false).apply {
            requireViewById<RecyclerView>(R.id.download_method_list).apply {
                adapter = DownloadMethodAdapter()
                layoutManager = LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false)
                addItemDecoration(DividerItemDecoration(context, LinearLayoutManager.VERTICAL))
            }
        }

    private var serverRequest: Job? = null

    private fun requestFromServer() {
        if (serverRequest?.isActive == true) return
        serverRequest = viewLifecycleOwner.lifecycleScope.launch {
            val client = ServerClient(requireContext())
            if (!client.isConfigured()) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.server_not_configured_title)
                    .setMessage(R.string.server_not_configured_message)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.server_open_settings) { _, _ ->
                        startActivity(Intent(requireContext(), SettingsActivity::class.java))
                    }
                    .show()
                return@launch
            }

            showProgressBar(-1)
            val status = requireView().requireViewById<TextView>(R.id.download_method_status)
            status.isVisible = true
            status.setText(R.string.server_requesting)
            try {
                val profile = client.requestProfile()
                if (requireContext().profileStore.snapshot.profiles.any { it.iccid == profile.iccid }) {
                    client.forgetRequest()
                    status.setText(R.string.download_wizard_error_iccid_already)
                    return@launch
                }
                state.smdp = profile.activationCode.address
                state.matchingId = profile.activationCode.matchingId
                state.confirmationCode = profile.confirmationCode
                state.confirmationCodeRequired =
                    profile.activationCode.confirmationCodeRequired && profile.confirmationCode == null
                state.fromServer = true
                state.msisdn = profile.msisdn
                state.orderId = profile.orderId
                // Nothing left to ask, unless the server did not know the confirmation code
                gotoNextFragment(
                    if (state.confirmationCodeRequired) DownloadWizardDetailsFragment() else
                        DownloadWizardProgressFragment()
                )
            } catch (e: AutomationException) {
                status.text = getString(R.string.server_failed, describe(e))
            } finally {
                hideProgressBar()
            }
        }
    }

    private fun describe(e: AutomationException): String = when (e.code) {
        AutomationException.SERVER_UNAUTHORIZED -> getString(R.string.server_error_unauthorized)
        AutomationException.SERVER_UNREACHABLE -> getString(R.string.server_error_unreachable)
        AutomationException.SERVER_TIMEOUT -> getString(R.string.server_error_timeout)
        AutomationException.SERVER_BAD_RESPONSE -> getString(R.string.server_error_bad_response)
        // In the server's own words
        else -> e.message!!.substringAfter(": ")
    }

    private fun handleLoadFromClipboard() {
        val clipboard = requireContext().getSystemService(ClipboardManager::class.java)
        val text = clipboard.primaryClip?.getItemAt(0)?.text

        if (text == null) {
            val resId = R.string.profile_download_no_lpa_string
            Toast.makeText(requireContext(), resId, Toast.LENGTH_SHORT).show()
            return
        }

        processLpaString(text.toString())
    }

    private fun extractLpaString(input: String): String {
        val prefix = "LPA:1$"
        if (input.startsWith(prefix, ignoreCase = true)) return input
        val uri = input.toUri()
        return uri.queryParameterNames.flatMap(uri::getQueryParameters)
            .firstOrNull { it.startsWith(prefix, ignoreCase = true) }
            ?: throw IllegalArgumentException("No LPA string found in input")
    }

    private fun processLpaString(input: String) {
        try {
            val parsed = LPAString.parse(extractLpaString(input))
            state.smdp = parsed.address
            state.matchingId = parsed.matchingId
            state.confirmationCodeRequired = parsed.confirmationCodeRequired
            gotoNextFragment(DownloadWizardDetailsFragment())
        } catch (_: IllegalArgumentException) {
            AlertDialog.Builder(requireContext(), R.style.AlertDialogTheme)
                .setTitle(R.string.profile_download_incorrect_lpa_string)
                .setMessage(R.string.profile_download_incorrect_lpa_string_message)
                .setCancelable(true)
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private inner class DownloadMethodViewHolder(private val root: View) : ViewHolder(root) {
        private val icon = root.requireViewById<ImageView>(R.id.download_method_icon)
        private val title = root.requireViewById<TextView>(R.id.download_method_title)

        fun bind(item: DownloadMethod) {
            icon.setImageResource(item.iconRes)
            title.setText(item.titleRes)
            // If the user elected to use another download method, reset the confirmation code flag too
            root.setOnClickListener {
                state.confirmationCodeRequired = false
                state.fromServer = false
                state.msisdn = ""
                state.orderId = ""
                item.onClick()
            }
        }
    }

    private inner class DownloadMethodAdapter : RecyclerView.Adapter<DownloadMethodViewHolder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): DownloadMethodViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.download_method_item, parent, false)
            return DownloadMethodViewHolder(view)
        }

        override fun getItemCount(): Int = downloadMethods.size

        override fun onBindViewHolder(holder: DownloadMethodViewHolder, position: Int) =
            holder.bind(downloadMethods[position])
    }
}
