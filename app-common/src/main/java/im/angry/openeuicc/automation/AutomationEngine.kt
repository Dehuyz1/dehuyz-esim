package im.angry.openeuicc.automation

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager
import android.util.Log
import im.angry.openeuicc.core.EuiccChannel
import im.angry.openeuicc.core.EuiccChannelManager
import im.angry.openeuicc.service.EuiccChannelManagerService
import im.angry.openeuicc.service.EuiccChannelManagerService.Companion.waitDone
import im.angry.openeuicc.ui.wizard.launchProfileDownload
import im.angry.openeuicc.util.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import net.typeblog.lpac_jni.LocalProfileAssistant
import net.typeblog.lpac_jni.ProfileDownloadInput

/** Runs commands against the card. Refuses anything that could leave it without an active profile. */
class AutomationEngine(
    private val context: Context,
    private val service: EuiccChannelManagerService,
    private val hasService: (iccid: String) -> Boolean = context::hasServiceWith,
    private val signalPollMillis: Long = 5_000L,
) {
    companion object {
        private const val TAG = "AutomationEngine"
        private const val RECONNECT_TIMEOUT_MILLIS = 30_000L
        private const val RETRY_DELAY_MILLIS = 2_000L

        // With the default interval, a new profile gets 2 minutes to find its network
        private const val SIGNAL_CHECKS = 24
        private const val SIGNAL_CHECKS_IN_A_ROW = 2
    }

    private data class Port(val slotId: Int, val portId: Int, val seId: EuiccChannel.SecureElementId)

    private val store = context.profileStore
    private val manager: EuiccChannelManager get() = service.euiccChannelManager

    /** Returns extra output variables. Throws AutomationException. */
    suspend fun run(command: AutomationCommand, deleteConfirmed: Boolean = false): Map<String, String> {
        when (command.action) {
            AutomationCommand.Action.SWITCH -> switch(command.target)
            AutomationCommand.Action.ADD_FROM_SERVER -> return addFromServer(command.selector)
            AutomationCommand.Action.ADD_FROM_CODE -> return addFromCode(command)
            AutomationCommand.Action.DELETE -> delete(
                command.target,
                ask = !deleteConfirmed && !context.preferenceRepository.automationHeadlessDeleteFlow.first()
            )

            AutomationCommand.Action.REPLACE -> return replace(command)
            AutomationCommand.Action.SET_METADATA -> {
                val iccid = findTarget(command.target).iccid
                store.updateMetadata(iccid) {
                    it.copy(
                        msisdn = command.msisdn ?: it.msisdn,
                        orderId = command.orderId ?: it.orderId,
                        notes = command.notes ?: it.notes,
                    )
                }
            }

            AutomationCommand.Action.RENAME -> rename(command.target, command.nickname)
            AutomationCommand.Action.REFRESH -> refresh()
        }
        return emptyMap()
    }

    /** Reads the profile list from the card itself. */
    suspend fun refresh(): CardSnapshot = read().second

    private suspend fun read(): Pair<Port, CardSnapshot> {
        service.waitForForegroundTask()
        return try {
            readOnce()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            // The modem may just be busy with the chip, for example right after a switch
            Log.w(TAG, "Could not read the card, trying once more", e)
            delay(RETRY_DELAY_MILLIS)
            readWithReport()
        }
    }

    private suspend fun readWithReport(): Pair<Port, CardSnapshot> = try {
        readOnce()
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        Log.w(TAG, "Could not read the card", e)
        context.profileEvents.onCardError(AutomationException.CARD_UNREACHABLE)
        throw AutomationException(AutomationException.CARD_UNREACHABLE, e.message)
    }

    private suspend fun readOnce(): Pair<Port, CardSnapshot> {
        val (slotId, portId) = manager.flowInternalEuiccPorts().firstOrNull()
            ?: throw EuiccChannelManager.EuiccChannelNotFoundException()
        val port = Port(slotId, portId, manager.flowEuiccSecureElements(slotId, portId).first())
        return port to manager.withEuiccChannel(port.slotId, port.portId, port.seId) { channel ->
            store.saveSnapshot(
                channel.lpa.profiles.operational,
                channel.lpa.euiccInfo2?.freeNvram ?: 0,
                channel.logicalSlotId
            )
        }
    }

    // Local data does not need the card, but a profile added elsewhere may not be known yet
    private suspend fun findTarget(target: String): CardProfile = try {
        store.snapshot.resolve(target)
    } catch (_: AutomationException) {
        refresh().resolve(target)
    }

    private suspend fun switch(target: String) {
        val (port, card) = read()
        val profile = card.resolve(target)
        if (profile.isActive) return

        val error = enable(port, profile.iccid)
        val after = runCatching { refresh() }.getOrNull()
        if (after == null) {
            // Can't verify; trust the outcome of the task
            if (error != null) throw AutomationException(AutomationException.SWITCH_FAILED, error.message)
            return
        }
        if (after.active == null && card.active != null) {
            Log.e(TAG, "No active profile after a failed switch, going back to the previous one")
            enable(port, card.active!!.iccid)
            runCatching { refresh() }
        }
        if (after.active?.iccid != profile.iccid) {
            throw AutomationException(AutomationException.SWITCH_FAILED, error?.message)
        }
    }

    private suspend fun enable(port: Port, iccid: String): Throwable? = service.launchProfileSwitchTask(
        port.slotId, port.portId, port.seId, iccid, enable = true, RECONNECT_TIMEOUT_MILLIS
    ).stateFlow.waitDone()

    /**
     * Swaps the active profile for a new one. The old one is deleted last, and only once the new one
     * has proven to work. Whatever goes wrong before that, the old one is still on the card.
     */
    private suspend fun replace(command: AutomationCommand): Map<String, String> {
        val old = refresh().active ?: throw AutomationException(AutomationException.TARGET_NOT_FOUND)
        val oldHadService = hasService(old.iccid)
        val result = if (command.code.isEmpty()) addFromServer(command.selector) else addFromCode(command)
        val new = result.getValue("new_iccid")
        switch(new)

        if (!awaitService(new)) {
            // Better the old network than none
            if (oldHadService) switch(old.iccid)
            throw AutomationException(AutomationException.NEW_NO_SERVICE)
        }
        // switch() trusts the task if the card can't be read. Before deleting, it has to be read.
        if (refresh().active?.iccid != new) throw AutomationException(AutomationException.SWITCH_FAILED)
        delete(old.iccid, ask = context.preferenceRepository.automationReplaceConfirmFlow.first())
        return result
    }

    private suspend fun awaitService(iccid: String): Boolean {
        var inARow = 0
        repeat(SIGNAL_CHECKS) {
            delay(signalPollMillis)
            inARow = if (hasService(iccid)) inARow + 1 else 0
            if (inARow == SIGNAL_CHECKS_IN_A_ROW) return true
        }
        return false
    }

    private suspend fun addFromCode(command: AutomationCommand): Map<String, String> {
        val card = refresh()
        if (card.isFull) throw AutomationException(AutomationException.CARD_FULL)
        val confirmationCode = command.confirmationCode.ifEmpty { null }
        return download(card, LPAString.parse(command.code), confirmationCode, ProfileMetadata())
    }

    private suspend fun addFromServer(selector: String): Map<String, String> {
        val client = ServerClient(context)
        return try {
            val card = refresh()
            // Check first: once handed out, a code can't be returned to the server
            if (card.isFull) throw AutomationException(AutomationException.CARD_FULL)
            val profile = client.requestProfile(selector)
            if (card.profiles.any { it.iccid == profile.iccid }) {
                client.forgetRequest(selector)
                throw AutomationException(AutomationException.DUPLICATE_PROFILE)
            }
            val metadata = ProfileMetadata(msisdn = profile.msisdn, orderId = profile.orderId)
            download(card, profile.activationCode, profile.confirmationCode, metadata) {
                client.onDownloadFinished(selector, it)
            }.also { context.profileEvents.onServerResult(it["new_iccid"], null) }
        } catch (e: AutomationException) {
            context.profileEvents.onServerResult(null, e.message)
            throw e
        }
    }

    @SuppressLint("MissingPermission", "HardwareIds")
    private suspend fun download(
        before: CardSnapshot,
        lpaString: LPAString,
        confirmationCode: String?,
        metadata: ProfileMetadata,
        onFinished: (Throwable?) -> Unit = {}
    ): Map<String, String> {
        val (port, _) = read()
        val (logicalSlotId, imei) = manager.withEuiccChannel(port.slotId, port.portId, port.seId) {
            it.logicalSlotId to runCatching {
                context.getSystemService(TelephonyManager::class.java).getImei(it.logicalSlotId)
            }.getOrNull()
        }
        val input = ProfileDownloadInput(lpaString.address, lpaString.matchingId, imei, confirmationCode)
        val error = launchProfileDownload(
            service, manager, logicalSlotId, port.seId, input, userMetadata = metadata
        ).stateFlow.waitDone()
        onFinished(error)
        if (error != null) {
            val reason = (error as? LocalProfileAssistant.ProfileDownloadException)?.lpaErrorReason
            throw AutomationException(AutomationException.DOWNLOAD_FAILED, reason ?: error.message)
        }
        val known = before.profiles.map { it.iccid }
        return mapOf("new_iccid" to refresh().profiles.find { it.iccid !in known }?.iccid.orNull())
    }

    private suspend fun delete(target: String, ask: Boolean) {
        val (port, card) = read()
        val profile = card.resolve(target)
        if (profile.isActive) throw AutomationException(AutomationException.PROFILE_ACTIVE)
        if (card.profiles.size < 2) throw AutomationException(AutomationException.LAST_PROFILE)

        if (ask) {
            context.startActivity(
                DeleteConfirmActivity.newIntent(context, profile.iccid)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            throw AutomationException(AutomationException.WAITING_CONFIRMATION)
        }

        service.launchProfileDeleteTask(port.slotId, port.portId, port.seId, profile.iccid)
            .stateFlow.waitDone()
        if (refresh().profiles.any { it.iccid == profile.iccid }) {
            throw AutomationException(AutomationException.DELETE_FAILED)
        }
    }

    private suspend fun rename(target: String, nickname: String) {
        val (port, card) = read()
        val iccid = card.resolve(target).iccid
        service.launchProfileRenameTask(port.slotId, port.portId, port.seId, iccid, nickname)
            .stateFlow.waitDone()
            ?.let { throw AutomationException(AutomationException.RENAME_FAILED, it.message) }
        refresh()
    }
}
