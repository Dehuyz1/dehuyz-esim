package im.angry.openeuicc.util

import android.content.Context
import androidx.core.content.edit
import im.angry.openeuicc.automation.AutomationException
import net.typeblog.lpac_jni.LocalProfileInfo
import org.json.JSONArray
import org.json.JSONObject

/**
 * User-owned data about a profile. None of this exists on the chip, so it only lives in this app.
 */
data class ProfileMetadata(
    val msisdn: String = "",
    val orderId: String = "",
    val notes: String = "",
    val activationCode: String = "",
)

data class CardProfile(
    val iccid: String,
    val name: String,
    val provider: String,
    val isActive: Boolean,
)

/** The card as last seen by this app, so that the tile and plugin conditions can answer instantly. */
data class CardSnapshot(
    val profiles: List<CardProfile>,
    val freeBytes: Int,
    val logicalSlotId: Int = -1, // tells which of the phone's SIMs this card is
    val newestIccid: String = "", // the last one downloaded by this app, may be gone by now
) {
    companion object {
        // shortcut: the chip has no "slots", this is one measured profile rounded up; replace with a
        // per-provider size if estimates turn out wrong
        const val PROFILE_SIZE_ESTIMATE = 32 * 1024

        val EMPTY = CardSnapshot(emptyList(), 0)
    }

    val active: CardProfile?
        get() = profiles.find { it.isActive }

    /** Some chips do not report free memory; we can't call those full. */
    val isFull: Boolean
        get() = freeBytes in 1..<PROFILE_SIZE_ESTIMATE

    /**
     * Find a profile by ICCID, position ("2" or "#2"), name, or a word that follows the card.
     */
    fun resolve(target: String): CardProfile {
        val text = target.trim()
        val matches = when {
            text.equals("active", ignoreCase = true) -> listOfNotNull(active)
            text.equals("inactive", ignoreCase = true) -> profiles.filterNot { it.isActive }
            text.equals("newest", ignoreCase = true) -> profiles.filter { it.iccid == newestIccid }
            text.equals("next", ignoreCase = true) -> listOfNotNull(neighbor(1))
            text.equals("prev", ignoreCase = true) -> listOfNotNull(neighbor(-1))
            text.matches(Regex("#?\\d{1,3}")) ->
                listOfNotNull(profiles.getOrNull(text.removePrefix("#").toInt() - 1))

            text.matches(Regex("\\d{18,20}[fF]?")) ->
                profiles.filter { it.iccid == text.trimEnd('f', 'F') }

            else -> profiles.filter { it.name.equals(text, ignoreCase = true) }
        }
        return when (matches.size) {
            1 -> matches[0]
            0 -> throw AutomationException(AutomationException.TARGET_NOT_FOUND)
            else -> throw AutomationException(AutomationException.TARGET_AMBIGUOUS)
        }
    }

    private fun neighbor(step: Int): CardProfile? {
        val current = profiles.indexOfFirst { it.isActive }
        if (current < 0 || profiles.size < 2) return null
        return profiles[(current + step).mod(profiles.size)]
    }
}

// shortcut: remembers a single eUICC; key the snapshot by EID if two chips are ever used at once
class ProfileStore(context: Context) {
    companion object {
        private const val KEY_SNAPSHOT = "snapshot"
        private const val KEY_NEWEST = "newest"
        private const val METADATA_PREFIX = "metadata_"
    }

    private val prefs = context.getSharedPreferences("profiles", Context.MODE_PRIVATE)

    fun metadata(iccid: String): ProfileMetadata {
        val json = JSONObject(prefs.getString(METADATA_PREFIX + iccid, null) ?: return ProfileMetadata())
        return ProfileMetadata(
            msisdn = json.optString("msisdn"),
            orderId = json.optString("order_id"),
            notes = json.optString("notes"),
            activationCode = json.optString("activation_code"),
        )
    }

    @Synchronized
    fun updateMetadata(iccid: String, transform: (ProfileMetadata) -> ProfileMetadata) {
        val new = transform(metadata(iccid))
        val json = JSONObject()
            .put("msisdn", new.msisdn.filter { it.isDigit() || it == '+' })
            .put("order_id", new.orderId.trim())
            .put("notes", new.notes)
            .put("activation_code", new.activationCode.trim())
        prefs.edit { putString(METADATA_PREFIX + iccid, json.toString()) }
    }

    fun removeMetadata(iccid: String) = prefs.edit { remove(METADATA_PREFIX + iccid) }

    var newestIccid: String
        get() = prefs.getString(KEY_NEWEST, "")!!
        set(iccid) = prefs.edit { putString(KEY_NEWEST, iccid) }

    val snapshot: CardSnapshot
        get() {
            val json = JSONObject(prefs.getString(KEY_SNAPSHOT, null) ?: return CardSnapshot.EMPTY)
            val profiles = json.getJSONArray("profiles")
            return CardSnapshot(
                (0..<profiles.length()).map(profiles::getJSONObject).map {
                    CardProfile(
                        it.getString("iccid"),
                        it.getString("name"),
                        it.getString("provider"),
                        it.getBoolean("active")
                    )
                },
                json.getInt("free_bytes"),
                json.optInt("logical_slot", -1),
                newestIccid
            )
        }

    @Synchronized
    fun saveSnapshot(snapshot: CardSnapshot) {
        val profiles = JSONArray(snapshot.profiles.map {
            JSONObject()
                .put("iccid", it.iccid)
                .put("name", it.name)
                .put("provider", it.provider)
                .put("active", it.isActive)
        })
        val json = JSONObject().put("profiles", profiles).put("free_bytes", snapshot.freeBytes)
            .put("logical_slot", snapshot.logicalSlotId)
        prefs.edit { putString(KEY_SNAPSHOT, json.toString()) }
    }

    fun saveSnapshot(profiles: List<LocalProfileInfo>, freeBytes: Int, logicalSlotId: Int) =
        CardSnapshot(
            profiles.map { CardProfile(it.iccid, it.displayName, it.providerName, it.isEnabled) },
            freeBytes,
            logicalSlotId,
            newestIccid
        ).also(::saveSnapshot)
}
