package im.angry.openeuicc.automation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.BadParcelableException
import android.os.Bundle
import android.util.Log
import im.angry.openeuicc.util.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/** Bundles come from other apps: anything malformed in them counts as "nothing there". */
internal fun Intent.safeExtras(key: String? = null): Bundle? = try {
    (if (key == null) extras else getBundleExtra(key))?.apply { keySet() }
} catch (_: BadParcelableException) {
    null
} catch (_: RuntimeException) {
    null
}

internal suspend fun Context.checkAuthorized(extras: Bundle?) {
    if (!preferenceRepository.automationEnabledFlow.first()) {
        throw AutomationException(AutomationException.AUTOMATION_OFF)
    }
    if (!tokenMatches(preferenceRepository.automationToken(), extras?.getString(AutomationCommand.EXTRA_TOKEN))) {
        throw AutomationException(AutomationException.UNAUTHORIZED)
    }
}

/**
 * Entry point for macros. Exported, so everything has to carry the token that our own plugin screen
 * (or the user, for plain intents) put into the macro.
 */
class AutomationReceiver : BroadcastReceiver() {
    companion object {
        private const val TAG = "AutomationReceiver"
        // Broadcasts have to be answered within 10 seconds
        private const val ANSWER_TIMEOUT_MILLIS = 7_000L
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == "${context.packageName}.GET_ACTIVE_PROFILE") {
            // The context of a receiver is not allowed to bind to services
            answerActiveProfile(context.applicationContext, intent)
            return
        }
        val isPlugin = intent.action == PluginProtocol.ACTION_FIRE_SETTING
        val extras = intent.safeExtras(PluginProtocol.EXTRA_BUNDLE.takeIf { isPlugin })
        val error = try {
            runBlocking { context.checkAuthorized(extras) }
            val action = if (isPlugin) extras!!.getString(AutomationCommand.EXTRA_ACTION) else
                intent.action?.removePrefix("${context.packageName}.action.")
            AutomationService.startByMacro(
                context,
                AutomationCommand.parse(action, extras!!),
                extras.getString(AutomationCommand.EXTRA_HOST),
                intent.safeExtras()?.getString(PluginProtocol.EXTRA_COMPLETION_INTENT)
            )
            null
        } catch (e: AutomationException) {
            e.message
        } catch (e: IllegalStateException) {
            // The system does not let us start a service right now
            e.message
        }
        if (error != null) Log.w(TAG, "Rejected ${intent.action}: $error")

        if (!isOrderedBroadcast) return
        if (error == null) {
            resultCode = PluginProtocol.RESULT_PENDING
        } else {
            resultCode = PluginProtocol.RESULT_FAILED
            resultData = error
            PluginProtocol.putVariables(getResultExtras(true), mapOf("last_error" to error))
        }
    }

    private fun answerActiveProfile(context: Context, intent: Intent) {
        if (!isOrderedBroadcast) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                context.checkAuthorized(intent.safeExtras())
                val live = withTimeoutOrNull(ANSWER_TIMEOUT_MILLIS) {
                    runCatching { context.withEuiccService { AutomationEngine(context, it).refresh() } }.getOrNull()
                }
                val active = (live ?: context.profileStore.snapshot).active
                val metadata = active?.let { context.profileStore.metadata(it.iccid) }
                pending.resultData = JSONObject()
                    .put("iccid", active?.iccid.orNull())
                    .put("msisdn", metadata?.msisdn.orNull())
                    .put("order_id", metadata?.orderId.orNull())
                    .put("provider", active?.provider.orNull())
                    .put("state", if (active == null) "null" else "enabled")
                    // false: the card did not answer in time, this is what we last knew
                    .put("live", live != null)
                    .toString()
            } catch (e: AutomationException) {
                pending.resultData = JSONObject().put("error", e.code).toString()
            } finally {
                pending.finish()
            }
        }
    }
}
