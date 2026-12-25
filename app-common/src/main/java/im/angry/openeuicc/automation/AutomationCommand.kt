package im.angry.openeuicc.automation

import android.content.Context
import android.os.Bundle
import im.angry.openeuicc.util.*
import java.security.MessageDigest

/** [code] is a stable, documented value which macros can compare against. */
class AutomationException(val code: String, detail: String? = null) :
    Exception(if (detail == null) code else "$code: $detail") {
    companion object {
        const val AUTOMATION_OFF = "automation_off"
        const val UNAUTHORIZED = "unauthorized"
        const val INVALID_COMMAND = "invalid_command"
        const val TARGET_NOT_FOUND = "target_not_found"
        const val TARGET_AMBIGUOUS = "target_ambiguous"
        const val PROFILE_ACTIVE = "profile_active"
        const val LAST_PROFILE = "last_profile"
        const val BUSY = "busy"
        const val WAITING_CONFIRMATION = "waiting_confirmation"
        const val CARD_UNREACHABLE = "card_unreachable"
        const val CARD_FULL = "card_full"
        const val DUPLICATE_PROFILE = "duplicate_profile"
        const val SWITCH_FAILED = "switch_failed"
        const val NEW_NO_SERVICE = "new_no_service"
        const val DOWNLOAD_FAILED = "download_failed"
        const val DELETE_FAILED = "delete_failed"
        const val RENAME_FAILED = "rename_failed"
        const val SERVER_NOT_CONFIGURED = "server_not_configured"
        const val SERVER_UNAUTHORIZED = "server_unauthorized"
        const val SERVER_REJECTED = "server_rejected"
        const val SERVER_UNREACHABLE = "server_unreachable"
        const val SERVER_TIMEOUT = "server_timeout"
        const val SERVER_BAD_RESPONSE = "server_bad_response"
    }
}

/**
 * One request to do something with the card. The same extras are used by the plugin bundle and by
 * plain intents, so that there is only one format to validate and to document.
 */
data class AutomationCommand(
    val action: Action,
    val target: String = "",
    val code: String = "",
    val confirmationCode: String = "",
    val selector: String = "",
    // null means "leave as is" for the metadata fields
    val msisdn: String? = null,
    val orderId: String? = null,
    val notes: String? = null,
    val nickname: String = "",
) {
    enum class Action { SWITCH, ADD_FROM_SERVER, ADD_FROM_CODE, DELETE, REPLACE, SET_METADATA, RENAME, REFRESH }

    companion object {
        const val EXTRA_ACTION = "action"
        const val EXTRA_TARGET = "target"
        const val EXTRA_ICCID = "iccid" // alias of target for plain intents
        const val EXTRA_CODE = "activation_code"
        const val EXTRA_CONFIRMATION_CODE = "confirmation_code"
        const val EXTRA_SELECTOR = "selector"
        const val EXTRA_MSISDN = "msisdn"
        const val EXTRA_ORDER_ID = "order_id"
        const val EXTRA_NOTES = "notes"
        const val EXTRA_NICKNAME = "nickname"
        const val EXTRA_TOKEN = "token"
        const val EXTRA_HOST = "host"

        /** Throws AutomationException if the command could not possibly be executed. */
        fun parse(actionName: String?, extras: Bundle): AutomationCommand {
            val action = Action.entries.find { it.name == actionName }
                ?: throw AutomationException(AutomationException.INVALID_COMMAND, "action")
            val command = AutomationCommand(
                action,
                target = (extras.text(EXTRA_TARGET) ?: extras.text(EXTRA_ICCID)).orEmpty().trim(),
                code = extras.text(EXTRA_CODE).orEmpty().trim(),
                confirmationCode = extras.text(EXTRA_CONFIRMATION_CODE).orEmpty().trim(),
                selector = extras.text(EXTRA_SELECTOR).orEmpty().trim(),
                msisdn = extras.text(EXTRA_MSISDN),
                orderId = extras.text(EXTRA_ORDER_ID),
                notes = extras.text(EXTRA_NOTES),
                nickname = extras.text(EXTRA_NICKNAME).orEmpty().trim(),
            )
            command.missingExtra?.let {
                throw AutomationException(AutomationException.INVALID_COMMAND, it)
            }
            return command
        }

        // Numbers may arrive as int / long extras depending on how the sender typed them
        @Suppress("DEPRECATION")
        private fun Bundle.text(key: String): String? = get(key)?.toString()?.take(1024)
    }

    /** Name of the extra that must be filled in for this action to make sense. */
    val missingExtra: String?
        get() = when (action) {
            Action.SWITCH, Action.DELETE -> EXTRA_TARGET.takeIf { target.isEmpty() }
            Action.SET_METADATA -> when {
                target.isEmpty() -> EXTRA_TARGET
                msisdn == null && orderId == null && notes == null -> EXTRA_MSISDN
                else -> null
            }

            Action.RENAME -> when {
                target.isEmpty() -> EXTRA_TARGET
                nickname.isEmpty() -> EXTRA_NICKNAME
                else -> null
            }

            Action.ADD_FROM_CODE -> EXTRA_CODE.takeIf { runCatching { LPAString.parse(code) }.isFailure }
            Action.REPLACE -> when {
                // It is always the active profile that gets replaced, and deleted in the end
                target.isNotEmpty() -> EXTRA_TARGET
                code.isEmpty() -> null // comes from the server
                else -> EXTRA_CODE.takeIf { runCatching { LPAString.parse(code) }.isFailure }
            }

            Action.ADD_FROM_SERVER, Action.REFRESH -> null
        }

    fun toBundle() = Bundle().apply {
        putString(EXTRA_ACTION, action.name)
        mapOf(
            EXTRA_TARGET to target,
            EXTRA_CODE to code,
            EXTRA_CONFIRMATION_CODE to confirmationCode,
            EXTRA_SELECTOR to selector,
            EXTRA_NICKNAME to nickname,
        ).filterValues(String::isNotEmpty).forEach(::putString)
        msisdn?.let { putString(EXTRA_MSISDN, it) }
        orderId?.let { putString(EXTRA_ORDER_ID, it) }
        notes?.let { putString(EXTRA_NOTES, it) }
    }
}

fun tokenMatches(expected: String, actual: String?) = expected.isNotEmpty() && actual != null &&
    MessageDigest.isEqual(expected.encodeToByteArray(), actual.encodeToByteArray())

/** The variables handed to macros after every action, event and condition. */
fun Context.outputVariables(lastError: String = ""): Map<String, String> {
    val card = profileStore.snapshot
    return card.outputVariables(
        card.active?.let { profileStore.metadata(it.iccid) } ?: ProfileMetadata(),
        readSignalStatus(),
        lastError
    )
}

fun CardSnapshot.outputVariables(metadata: ProfileMetadata, signal: SignalStatus, lastError: String) =
    mapOf(
        "active_iccid" to active?.iccid.orNull(),
        "active_name" to active?.name.orNull(),
        "active_msisdn" to metadata.msisdn.orNull(),
        "active_provider" to active?.provider.orNull(),
        "active_order_id" to metadata.orderId.orNull(),
        "active_slot" to (profiles.indexOfFirst { it.isActive } + 1).toString(),
        "active_has_service" to signal.hasService?.toString().orNull(),
        "active_signal" to signal.level?.toString().orNull(),
        "profile_count" to profiles.size.toString(),
        "free_slots" to (freeBytes / CardSnapshot.PROFILE_SIZE_ESTIMATE).toString(),
        "free_bytes" to freeBytes.toString(),
        "last_error" to lastError,
    )

/** Macro apps can't tell an empty variable from an unset one, so a missing value is spelled out. */
fun String?.orNull(): String = if (isNullOrEmpty()) "null" else this
