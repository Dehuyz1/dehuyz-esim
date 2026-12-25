package im.angry.openeuicc.automation

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import im.angry.openeuicc.common.R
import im.angry.openeuicc.core.EuiccChannel
import im.angry.openeuicc.core.EuiccChannelManager
import im.angry.openeuicc.util.*
import kotlinx.coroutines.flow.first
import net.typeblog.lpac_jni.LocalProfileInfo
import org.json.JSONObject
import java.util.UUID

enum class EventType { SWITCHED, DOWNLOADED, DELETED, SERVER_RESULT, CARD_ERROR, SERVICE_LOST, SERVICE_RESTORED }

/** Something that happened, waiting for a macro app to come and ask about it. */
data class RecordedEvent(val id: Int, val type: EventType, val variables: Map<String, String>)

/**
 * Tells the user and allowed macro apps about changes on the card.
 *
 * The first three functions are called from the one place every change passes through
 * (EuiccChannelManagerService), so they fire no matter who asked for the change.
 */
class ProfileEvents(private val context: Context) {
    companion object {
        private const val TAG = "ProfileEvents"
        private const val CHANNEL_ID = "active_profile"
        private const val NOTIFICATION_ID = 2000
        private const val KEY_EVENTS = "events"
        private const val EVENTS_KEPT = 8
    }

    private val store get() = context.profileStore
    private val prefs = context.getSharedPreferences("events", Context.MODE_PRIVATE)

    suspend fun onSwitched(before: List<LocalProfileInfo>, iccid: String, enable: Boolean, slotId: Int) =
        safely(slotId) {
            if (before.isNotEmpty()) {
                store.saveSnapshot(store.snapshot.copy(profiles = before.operational.map {
                    val active = if (it.iccid == iccid) enable else it.isEnabled && !enable
                    CardProfile(it.iccid, it.displayName, it.providerName, active)
                }))
            }
            val provider = before.find { it.iccid == iccid }?.providerName
            if (enable) notifyActive(iccid, provider) else
                NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)

            val extras = profileExtras(iccid, provider) + ("state" to if (enable) "enabled" else "disabled")
            broadcast(extras)
            record(EventType.SWITCHED, extras)
        }

    suspend fun onDownloaded(iccid: String, slotId: Int, channel: EuiccChannel) = safely(slotId) {
        store.newestIccid = iccid
        // The new profile is not in the snapshot yet. If reading fails, announce it with what is known.
        runCatching {
            store.saveSnapshot(
                channel.lpa.profiles.operational,
                channel.lpa.euiccInfo2?.freeNvram ?: 0,
                channel.logicalSlotId
            )
        }.onFailure { Log.w(TAG, "Could not read the card after a download", it) }
        record(EventType.DOWNLOADED, profileExtras(iccid, null))
    }

    suspend fun onDeleted(iccid: String, provider: String?, slotId: Int, freeBytes: Int?) = safely(slotId) {
        val extras = profileExtras(iccid, provider)
        store.removeMetadata(iccid)
        store.saveSnapshot(store.snapshot.let { card ->
            card.copy(
                profiles = card.profiles.filterNot { it.iccid == iccid },
                freeBytes = freeBytes ?: card.freeBytes
            )
        })
        record(EventType.DELETED, extras)
    }

    suspend fun onServerResult(iccid: String?, error: String?) = safely {
        record(
            EventType.SERVER_RESULT,
            profileExtras(iccid.orNull(), null) +
                ("result" to if (error == null) "ok" else "failed"),
            error.orEmpty()
        )
    }

    suspend fun onCardError(error: String) = safely {
        record(EventType.CARD_ERROR, emptyMap(), error)
    }

    suspend fun onServiceChanged(hasService: Boolean) = safely {
        record(if (hasService) EventType.SERVICE_RESTORED else EventType.SERVICE_LOST, emptyMap())
    }

    // A listener problem must never make a card operation look like it failed
    private suspend fun safely(slotId: Int = 0, block: suspend () -> Unit) {
        // Cards in a USB reader are not the phone's SIM
        if (slotId == EuiccChannelManager.USB_CHANNEL_ID) return
        try {
            block()
        } catch (e: Exception) {
            Log.e(TAG, "Could not announce a card event", e)
        }
    }

    private fun profileExtras(iccid: String, provider: String?): Map<String, String> {
        val metadata = store.metadata(iccid)
        return mapOf(
            "iccid" to iccid,
            "msisdn" to metadata.msisdn.orNull(),
            "order_id" to metadata.orderId.orNull(),
            "provider" to (provider ?: store.snapshot.profiles.find { it.iccid == iccid }?.provider).orNull(),
        )
    }

    private suspend fun broadcast(extras: Map<String, String>) {
        val preferences = context.preferenceRepository
        if (!preferences.automationEnabledFlow.first()) return
        for (packageName in preferences.automationAllowedPackages()) {
            val intent = Intent("${context.packageName}.PROFILE_SWITCHED").setPackage(packageName)
            extras.forEach(intent::putExtra)
            context.sendBroadcast(intent)
        }
    }

    private suspend fun record(type: EventType, extras: Map<String, String>, error: String = "") {
        val event = RecordedEvent(
            UUID.randomUUID().hashCode(),
            type,
            context.outputVariables(error) + extras.mapKeys { "event_${it.key}" }
        )
        synchronized(this) {
            val events = (recordedEvents() + event).takeLast(EVENTS_KEPT).associate {
                it.id.toString() to JSONObject(it.variables + ("type" to it.type.name))
            }
            prefs.edit(commit = true) { putString(KEY_EVENTS, JSONObject(events).toString()) }
        }
        requestQueries(event.id)
    }

    fun recordedEvent(id: Int) = recordedEvents().find { it.id == id }

    private fun recordedEvents(): List<RecordedEvent> {
        val json = JSONObject(prefs.getString(KEY_EVENTS, null) ?: return emptyList())
        return json.keys().asSequence().map { id ->
            val event = json.getJSONObject(id)
            RecordedEvent(
                id.toInt(),
                EventType.valueOf(event.getString("type")),
                event.keys().asSequence().filter { it != "type" }.associateWith(event::getString)
            )
        }.toList()
    }

    /** Ask macro apps to come back and check their plugin events and conditions. */
    suspend fun requestQueries(eventId: Int?) {
        val preferences = context.preferenceRepository
        if (!preferences.automationEnabledFlow.first()) return
        for (packageName in preferences.automationAllowedPackages()) {
            val activities = listOfNotNull(
                EventEditActivity::class.java.takeIf { eventId != null },
                ConditionEditActivity::class.java
            )
            for (activity in activities) {
                val intent = Intent(PluginProtocol.ACTION_REQUEST_QUERY)
                    .setPackage(packageName)
                    .putExtra(PluginProtocol.EXTRA_ACTIVITY, activity.name)
                if (eventId != null) {
                    intent.putExtra(
                        PluginProtocol.EXTRA_PASS_THROUGH_DATA,
                        Bundle().apply { putInt(PluginProtocol.KEY_MESSAGE_ID, eventId) }
                    )
                }
                context.sendBroadcast(intent)
            }
        }
    }

    private fun notifyActive(iccid: String, provider: String?) {
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return

        val manager = NotificationManagerCompat.from(context)
        manager.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(context.getString(R.string.notification_active_profile_channel))
                .build()
        )
        // Macros parse this text, keep its shape in sync with setup/OTOMASI.md
        val text = context.getString(
            R.string.notification_active_profile_text,
            store.metadata(iccid).msisdn.orNull(), provider.orNull(), iccid
        )
        val name = store.snapshot.active?.name ?: provider.orNull()
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_sim)
            .setContentTitle(context.getString(R.string.notification_active_profile_title, name))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            // Hides the phone number on a locked screen
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open?.let { PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE) })
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }
}
