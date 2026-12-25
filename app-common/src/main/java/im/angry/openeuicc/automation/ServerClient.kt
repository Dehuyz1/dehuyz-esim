package im.angry.openeuicc.automation

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.core.content.edit
import im.angry.openeuicc.util.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import net.typeblog.lpac_jni.LocalProfileAssistant
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** What the user's own server hands out for one eSIM. */
data class ServerProfile(
    val activationCode: LPAString,
    val confirmationCode: String?,
    val iccid: String?,
    val msisdn: String,
    val orderId: String,
)

/**
 * Asks the user's server for an activation code. See setup/API_SERVER.md for the protocol.
 */
class ServerClient(private val context: Context) {
    companion object {
        private const val TAG = "ServerClient"
        private const val KEY_REQUEST_ID = "request_id_"
        private const val POLL_TIMEOUT_MILLIS = 120_000L
        private const val MAX_RESPONSE_BYTES = 64 * 1024

        /** Returns null if the server is still working on it. */
        fun parseResponse(status: Int, body: String): ServerProfile? {
            fun fail(code: String, detail: String? = null): Nothing = throw AutomationException(code, detail)

            val json = try {
                JSONObject(body)
            } catch (_: JSONException) {
                null
            }

            fun field(name: String): String? =
                json?.takeUnless { it.isNull(name) }?.optString(name)?.trim()?.ifEmpty { null }

            when (status) {
                200 -> {}
                202 -> return null
                401, 403 -> fail(AutomationException.SERVER_UNAUTHORIZED)
                else -> fail(
                    AutomationException.SERVER_REJECTED,
                    field("message") ?: field("error") ?: "HTTP $status"
                )
            }

            val lpaString = try {
                LPAString.parse(field("activation_code").orEmpty())
            } catch (_: IllegalArgumentException) {
                fail(AutomationException.SERVER_BAD_RESPONSE, "activation_code")
            }
            return ServerProfile(
                lpaString,
                field("confirmation_code"),
                field("iccid")?.trimEnd('f', 'F'),
                field("msisdn").orEmpty(),
                field("order_id").orEmpty()
            )
        }
    }

    private val prefs = context.getSharedPreferences("server", Context.MODE_PRIVATE)

    /**
     * The same request ID is reused until the code is installed or found to be bad, so that a lost
     * connection does not make the server hand out (and bill) a second eSIM.
     */
    private fun requestId(selector: String): String = prefs.getString(KEY_REQUEST_ID + selector, null)
        ?: UUID.randomUUID().toString()
            .also { prefs.edit(commit = true) { putString(KEY_REQUEST_ID + selector, it) } }

    fun forgetRequest(selector: String = "") = prefs.edit { remove(KEY_REQUEST_ID + selector) }

    /** Keep the request only when the code never got its chance to be used. */
    fun onDownloadFinished(selector: String, error: Throwable?) {
        val interrupted = (error as? LocalProfileAssistant.ProfileDownloadException)
            ?.let { it.lastHttpException != null || it.lastApduException != null }
            ?: (error != null)
        if (!interrupted) forgetRequest(selector)
    }

    suspend fun isConfigured(): Boolean =
        context.preferenceRepository.serverUrlFlow.first().isNotBlank() &&
            context.preferenceRepository.serverApiKeyFlow.first().isNotBlank()

    suspend fun requestProfile(selector: String = ""): ServerProfile = withContext(Dispatchers.IO) {
        if (!isConfigured()) throw AutomationException(AutomationException.SERVER_NOT_CONFIGURED)
        val url = context.preferenceRepository.serverUrlFlow.first().trim()
        val apiKey = context.preferenceRepository.serverApiKeyFlow.first().trim()

        val request = JSONObject()
            .put("request_id", requestId(selector))
            .put("selector", selector.ifEmpty { JSONObject.NULL })
            .put("app_version", context.selfAppVersion)
            .toString()

        val deadline = SystemClock.elapsedRealtime() + POLL_TIMEOUT_MILLIS
        while (true) {
            val (status, body, retryAfter) = try {
                post(URL(url), apiKey, request)
            } catch (e: IOException) {
                Log.w(TAG, "Request failed", e)
                throw AutomationException(AutomationException.SERVER_UNREACHABLE, e.message)
            } catch (e: IllegalArgumentException) {
                // e.g. a header value with a line break in it
                throw AutomationException(AutomationException.SERVER_UNREACHABLE, e.message)
            }
            val profile = try {
                parseResponse(status, body)
            } catch (e: AutomationException) {
                // A definite "no" ends this request; the next attempt is a new one
                if (e.code == AutomationException.SERVER_REJECTED && status < 500) forgetRequest(selector)
                throw e
            }
            if (profile != null) return@withContext profile

            val waitMillis = retryAfter.coerceIn(2, 30) * 1000L
            if (SystemClock.elapsedRealtime() + waitMillis > deadline) {
                throw AutomationException(AutomationException.SERVER_TIMEOUT)
            }
            delay(waitMillis)
        }
        @Suppress("UNREACHABLE_CODE")
        error("unreachable")
    }

    private data class Response(val status: Int, val body: String, val retryAfterSeconds: Int)

    private fun post(url: URL, apiKey: String, body: String): Response {
        val conn = url.openConnection() as? HttpURLConnection ?: throw IOException("Not an HTTP URL")
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 30_000
            // Never carry the API key over to wherever a redirect points
            conn.instanceFollowRedirects = false
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Authorization", "Bearer $apiKey")
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Accept", "application/json")
            conn.outputStream.use { it.write(body.encodeToByteArray()) }

            val status = conn.responseCode
            val stream = if (status >= 400) conn.errorStream else conn.inputStream
            return Response(
                status,
                stream?.use(::readLimited).orEmpty(),
                conn.getHeaderField("Retry-After")?.toIntOrNull() ?: 5
            )
        } finally {
            conn.disconnect()
        }
    }

    private fun readLimited(stream: InputStream): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = stream.read(buffer)
            if (count < 0) return out.toByteArray().decodeToString()
            out.write(buffer, 0, count)
            if (out.size() > MAX_RESPONSE_BYTES) throw IOException("Response too large")
        }
    }
}
