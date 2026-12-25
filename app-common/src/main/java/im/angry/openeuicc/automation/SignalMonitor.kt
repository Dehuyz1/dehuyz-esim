package im.angry.openeuicc.automation

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.telephony.ServiceState
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.core.content.edit
import im.angry.openeuicc.util.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.time.Duration.Companion.seconds

/** Null means that we can't tell, for example while the radio is switched off. */
data class SignalStatus(val hasService: Boolean?, val level: Int?) {
    companion object {
        val UNKNOWN = SignalStatus(null, null)
    }
}

@SuppressLint("MissingPermission")
private fun Context.cardSubscription(): SubscriptionInfo? {
    val slot = profileStore.snapshot.logicalSlotId
    return if (slot < 0) null else
        getSystemService(SubscriptionManager::class.java).getActiveSubscriptionInfoForSimSlotIndex(slot)
}

@SuppressLint("MissingPermission")
fun Context.readSignalStatus(): SignalStatus = try {
    val subscription = cardSubscription()
    if (subscription == null) SignalStatus.UNKNOWN else {
        val tm = getSystemService(TelephonyManager::class.java)
            .createForSubscriptionId(subscription.subscriptionId)
        val hasService = when (tm.serviceState?.state) {
            ServiceState.STATE_IN_SERVICE -> true
            ServiceState.STATE_OUT_OF_SERVICE, ServiceState.STATE_EMERGENCY_ONLY -> false
            else -> null
        }
        SignalStatus(hasService, tm.signalStrength?.level)
    }
} catch (_: SecurityException) {
    SignalStatus.UNKNOWN
}

/** Right after a switch, Android can still report the network of the previous profile. */
fun Context.hasServiceWith(iccid: String): Boolean {
    val current = try {
        cardSubscription()?.iccId?.trimEnd('f', 'F')
    } catch (_: SecurityException) {
        null
    }
    return current == iccid && readSignalStatus().hasService == true
}

/**
 * Announces when the active profile loses or regains its network. Android wakes us up for this, so
 * nothing has to keep running in between. What to do about it is up to the user's macros.
 */
class ServiceStateReceiver : BroadcastReceiver() {
    companion object {
        private const val KEY_HAS_SERVICE = "has_service"

        // Long enough for a profile switch (5-9 seconds) or a short tunnel to not count as a loss.
        // A broadcast like this one has 60 seconds to finish.
        private val LOSS_CONFIRMATION = 20.seconds
        private val RECOVERY_CONFIRMATION = 2.seconds
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "android.intent.action.SERVICE_STATE") return // protected, only the system sends it
        if (!runBlocking { context.preferenceRepository.automationEnabledFlow.first() }) return

        val prefs = context.getSharedPreferences("signal", Context.MODE_PRIVATE)
        fun changedStatus() = context.readSignalStatus().hasService
            ?.takeIf { it != prefs.getBoolean(KEY_HAS_SERVICE, true) }

        val status = changedStatus() ?: return
        val wakeLock = context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "openeuicc:signal")
        wakeLock.acquire(30_000)
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                delay(if (status) RECOVERY_CONFIRMATION else LOSS_CONFIRMATION)
                if (changedStatus() != status) return@launch
                prefs.edit(commit = true) { putBoolean(KEY_HAS_SERVICE, status) }
                context.profileEvents.onServiceChanged(status)
            } finally {
                if (wakeLock.isHeld) wakeLock.release()
                pending.finish()
            }
        }
    }
}
