package im.angry.openeuicc.automation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import im.angry.openeuicc.util.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

enum class ConditionType { ACTIVE_IS, EXISTS, PROVIDER_IS, FREE_AT_LEAST, CARD_FULL, HAS_SERVICE, AUTOMATION_ON }

/** Answers "is this true right now?" from what we last saw on the card. */
fun CardSnapshot.satisfies(type: ConditionType, value: String, signal: SignalStatus): Boolean {
    fun resolved() = runCatching { resolve(value) }.getOrNull()
    return when (type) {
        ConditionType.ACTIVE_IS -> resolved()?.isActive == true
        ConditionType.EXISTS -> resolved() != null
        ConditionType.PROVIDER_IS -> active?.provider.equals(value.trim(), ignoreCase = true)
        ConditionType.FREE_AT_LEAST ->
            value.trim().toIntOrNull()?.let { freeBytes / CardSnapshot.PROFILE_SIZE_ESTIMATE >= it } == true

        ConditionType.CARD_FULL -> isFull
        ConditionType.HAS_SERVICE -> signal.hasService == true
        ConditionType.AUTOMATION_ON -> true
    }
}

/** Plugin conditions and events both ask through the same broadcast. */
class QueryReceiver : BroadcastReceiver() {
    companion object {
        const val EXTRA_CONDITION = "condition"
        const val EXTRA_EVENT = "event"
        const val EXTRA_VALUE = "value"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (!isOrderedBroadcast) return
        val extras = intent.safeExtras(PluginProtocol.EXTRA_BUNDLE)
        resultCode = PluginProtocol.RESULT_CONDITION_UNKNOWN

        val condition = ConditionType.entries.find { it.name == extras?.getString(EXTRA_CONDITION) }
        if (condition == ConditionType.AUTOMATION_ON) {
            // The one question that has to work while everything else is switched off
            val enabled = runBlocking { context.preferenceRepository.automationEnabledFlow.first() }
            resultCode = conditionResult(enabled)
            return
        }

        try {
            runBlocking { context.checkAuthorized(extras) }
        } catch (_: AutomationException) {
            return
        }

        if (condition != null) {
            val value = extras?.getString(AutomationCommand.EXTRA_TARGET) ?: extras?.getString(EXTRA_VALUE)
            resultCode = conditionResult(
                context.profileStore.snapshot.satisfies(condition, value.orEmpty(), context.readSignalStatus())
            )
            PluginProtocol.putVariables(getResultExtras(true), context.outputVariables())
            return
        }

        val expected = EventType.entries.find { it.name == extras?.getString(EXTRA_EVENT) } ?: return
        val event = intent.safeExtras(PluginProtocol.EXTRA_PASS_THROUGH_DATA)
            ?.takeIf { it.containsKey(PluginProtocol.KEY_MESSAGE_ID) }
            ?.let { context.profileEvents.recordedEvent(it.getInt(PluginProtocol.KEY_MESSAGE_ID)) }
        val matches = event?.type == expected
        resultCode = conditionResult(matches)
        if (matches) PluginProtocol.putVariables(getResultExtras(true), event!!.variables)
    }

    private fun conditionResult(satisfied: Boolean) =
        if (satisfied) PluginProtocol.RESULT_CONDITION_SATISFIED else PluginProtocol.RESULT_CONDITION_UNSATISFIED
}
