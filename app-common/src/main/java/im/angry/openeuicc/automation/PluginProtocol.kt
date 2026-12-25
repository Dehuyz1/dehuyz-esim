package im.angry.openeuicc.automation

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import java.net.URISyntaxException

/**
 * The Locale plugin protocol, plus the Tasker extensions (variables, events, waiting for the result)
 * which MacroDroid implements too. These are fixed strings, not worth pulling in a library for.
 *
 * Refs: <https://tasker.joaoapps.com/plugins.html>
 */
object PluginProtocol {
    private const val TAG = "PluginProtocol"

    const val ACTION_FIRE_SETTING = "com.twofortyfouram.locale.intent.action.FIRE_SETTING"
    const val ACTION_REQUEST_QUERY = "com.twofortyfouram.locale.intent.action.REQUEST_QUERY"
    const val EXTRA_BUNDLE = "com.twofortyfouram.locale.intent.extra.BUNDLE"
    const val EXTRA_BLURB = "com.twofortyfouram.locale.intent.extra.BLURB"
    const val EXTRA_ACTIVITY = "com.twofortyfouram.locale.intent.extra.ACTIVITY"

    const val RESULT_CONDITION_SATISFIED = 16
    const val RESULT_CONDITION_UNSATISFIED = 17
    const val RESULT_CONDITION_UNKNOWN = 18

    const val EXTRA_PASS_THROUGH_DATA = "net.dinglisch.android.tasker.extras.PASS_THROUGH_DATA"
    const val KEY_MESSAGE_ID = "net.dinglisch.android.tasker.MESSAGE_ID"
    const val EXTRA_RELEVANT_VARIABLES = "net.dinglisch.android.tasker.RELEVANT_VARIABLES"
    const val EXTRA_REQUESTED_TIMEOUT = "net.dinglisch.android.tasker.extras.REQUESTED_TIMEOUT"
    const val KEY_VARIABLE_REPLACE_KEYS = "net.dinglisch.android.tasker.extras.VARIABLE_REPLACE_KEYS"
    const val EXTRA_COMPLETION_INTENT = "net.dinglisch.android.tasker.extras.COMPLETION_INTENT"
    private const val EXTRA_VARIABLES = "net.dinglisch.android.tasker.extras.VARIABLES"
    private const val EXTRA_RESULT_CODE = "net.dinglisch.android.tasker.extras.RESULT_CODE"

    const val RESULT_OK = -1
    const val RESULT_FAILED = 2
    const val RESULT_PENDING = 3

    fun putVariables(extras: Bundle, variables: Map<String, String>) = extras.putBundle(
        EXTRA_VARIABLES,
        Bundle().apply { variables.forEach { (name, value) -> putString("%$name", value) } }
    )

    /**
     * Tell the macro app that an action is finished. The intent to send comes from outside, so it is
     * only ever delivered to the app which the user has set this action up in.
     */
    fun signalFinish(
        context: Context,
        completionUri: String,
        host: String,
        resultCode: Int,
        variables: Map<String, String>
    ) {
        val intent = try {
            Intent.parseUri(completionUri, Intent.URI_INTENT_SCHEME)
        } catch (e: URISyntaxException) {
            Log.w(TAG, "Bad completion intent", e)
            return
        }
        if (intent.component?.let { it.packageName != host } == true) return
        intent.selector = null
        intent.`package` = host
        intent.flags = 0
        intent.putExtra(EXTRA_RESULT_CODE, resultCode)
        intent.putExtra(EXTRA_VARIABLES, Bundle().apply {
            variables.forEach { (name, value) -> putString("%$name", value) }
        })
        context.sendBroadcast(intent)
    }
}
