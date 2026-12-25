package im.angry.openeuicc.automation

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import im.angry.openeuicc.util.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/** Read-only list of profiles at content://<package>.provider/profiles, for allowed apps only. */
class ProfileProvider : ContentProvider() {
    companion object {
        private const val READ_TIMEOUT_MILLIS = 20_000L
        private val COLUMNS =
            arrayOf("iccid", "provider", "state", "msisdn", "order_id", "nickname", "is_active")
    }

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor {
        val context = requireContext()
        val caller = callingPackage // verified by the system
        // Everything below is done as ourselves, not as the caller
        val identity = clearCallingIdentity()
        try {
            val allowed = runBlocking {
                context.preferenceRepository.automationEnabledFlow.first() &&
                    caller in context.preferenceRepository.automationAllowedPackages()
            }
            if (!allowed) throw SecurityException("$caller is not allowed to read eSIM profiles")
            require(uri.pathSegments == listOf("profiles")) { "Unknown URI $uri" }

            val card = runBlocking {
                withTimeoutOrNull(READ_TIMEOUT_MILLIS) {
                    runCatching { context.withEuiccService { AutomationEngine(context, it).refresh() } }.getOrNull()
                }
            } ?: context.profileStore.snapshot

            return MatrixCursor(COLUMNS).apply {
                card.profiles.forEach {
                    val metadata = context.profileStore.metadata(it.iccid)
                    addRow(
                        arrayOf(
                            it.iccid, it.provider, if (it.isActive) "enabled" else "disabled",
                            metadata.msisdn.orNull(), metadata.orderId.orNull(), it.name,
                            if (it.isActive) 1 else 0
                        )
                    )
                }
            }
        } finally {
            restoreCallingIdentity(identity)
        }
    }

    override fun getType(uri: Uri) = "vnd.android.cursor.dir/vnd.${context?.packageName}.profile"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()
}
