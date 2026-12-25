package im.angry.openeuicc.automation

import android.content.Intent
import android.os.Looper
import im.angry.openeuicc.service.EuiccChannelManagerService
import im.angry.openeuicc.testutil.MockEuiccChannel
import im.angry.openeuicc.testutil.MockEuiccChannelManager
import im.angry.openeuicc.testutil.MockLpa
import im.angry.openeuicc.testutil.TestOpenEuiccApplication
import im.angry.openeuicc.testutil.awaitMainLooper
import im.angry.openeuicc.util.preferenceRepository
import im.angry.openeuicc.util.profileStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import net.typeblog.lpac_jni.LocalProfileAssistant
import net.typeblog.lpac_jni.LocalProfileInfo
import net.typeblog.lpac_jni.ProfileClass
import net.typeblog.lpac_jni.ProfileDownloadCallback
import net.typeblog.lpac_jni.ProfileDownloadInput
import net.typeblog.lpac_jni.ProfileDownloadState
import net.typeblog.lpac_jni.RemoteProfileInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Runs commands through the real service against a card that remembers what was done to it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestOpenEuiccApplication::class)
class AutomationEngineTest {
    private class FakeCard(vararg names: String) : LocalProfileAssistant by MockLpa() {
        override var profiles = names.mapIndexed { index, name ->
            LocalProfileInfo(
                "896201000000000000$index",
                if (index == 0) LocalProfileInfo.State.Enabled else LocalProfileInfo.State.Disabled,
                name, "", "Provider $index", "", ProfileClass.Operational
            )
        }
        val active get() = profiles.find { it.state == LocalProfileInfo.State.Enabled }?.name
        val calls = mutableListOf<String>()
        var busyAnswers = 0
        var dropsActiveOnFailure = false
        var refusesDownload = false

        override fun downloadProfile(input: ProfileDownloadInput, callback: ProfileDownloadCallback) {
            calls += "download"
            callback.onStatusUpdate(ProfileDownloadState.ConfirmingDownload(
                RemoteProfileInfo("8962010000000000009", "New", "Provider", ProfileClass.Operational, emptyList())
            ))
            if (refusesDownload) throw LocalProfileAssistant.ProfileDownloadException("REFUSED", null, null, null, null)
            profiles = profiles + LocalProfileInfo(
                "8962010000000000009", LocalProfileInfo.State.Disabled, "New", "", "Provider", "", ProfileClass.Operational
            )
        }

        override fun enableProfile(iccid: String, refresh: Boolean): Boolean {
            calls += "enable ${iccid.last()}"
            if (busyAnswers > 0) {
                busyAnswers--
                if (dropsActiveOnFailure) activate(null)
                return false
            }
            activate(iccid)
            return true
        }

        private fun activate(iccid: String?) {
            profiles = profiles.map {
                val enabled = it.iccid == iccid
                it.copy(state = if (enabled) LocalProfileInfo.State.Enabled else LocalProfileInfo.State.Disabled)
            }
        }

        override fun disableProfile(iccid: String, refresh: Boolean): Boolean {
            calls += "disable ${iccid.last()}"
            activate(null)
            return true
        }

        override fun deleteProfile(iccid: String): Boolean {
            calls += "delete ${iccid.last()}"
            profiles = profiles.filterNot { it.iccid == iccid }
            return true
        }
    }

    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var card: FakeCard
    private lateinit var service: EuiccChannelManagerService

    @Before
    fun setUp() {
        card = FakeCard("A", "B", "C")
        TestOpenEuiccApplication.mockEuiccChannelManager = MockEuiccChannelManager(MockEuiccChannel(1, 0, card))
        service = Robolectric.buildService(EuiccChannelManagerService::class.java).get()
        // Preferences live as long as the process, so other tests can leave something behind
        runBlocking {
            context.preferenceRepository.automationHeadlessDeleteFlow.updatePreference(false)
            context.preferenceRepository.automationReplaceConfirmFlow.updatePreference(false)
        }
    }

    /** Returns the error code, or null if it worked. */
    private fun run(action: AutomationCommand.Action, target: String = "", confirmed: Boolean = false): String? =
        run(AutomationCommand(action, target), confirmed)

    /** [inService]: last digits of the ICCIDs which have a network. */
    private fun run(command: AutomationCommand, confirmed: Boolean = false, inService: String = ""): String? =
        runBlocking {
            val result = async(Dispatchers.Default) {
                runCatching {
                    AutomationEngine(context, service, { it.last() in inService }, signalPollMillis = 1)
                        .run(command, deleteConfirmed = confirmed)
                }
            }
            // Robolectric does not deliver the service's own start requests
            awaitMainLooper(30_000) {
                shadowOf(Looper.getMainLooper()).idle()
                if (shadowOf(context).nextStartedService != null) service.onStartCommand(Intent(), 0, 1)
                result.isCompleted
            }
            when (val error = result.await().exceptionOrNull()) {
                null -> null
                is AutomationException -> error.code
                else -> throw error
            }
        }

    @Test
    fun `switches, and never by disabling first`() {
        assertNull(run(AutomationCommand.Action.SWITCH, "B"))
        assertEquals("B", card.active)
        assertEquals(listOf("enable 1"), card.calls)
        assertEquals("B", context.profileStore.snapshot.active?.name)
    }

    @Test
    fun `switching to the active profile does nothing`() {
        assertNull(run(AutomationCommand.Action.SWITCH, "A"))
        assertTrue(card.calls.isEmpty())
    }

    @Test
    fun `a busy chip gets one more try`() {
        card.busyAnswers = 1
        assertNull(run(AutomationCommand.Action.SWITCH, "B"))
        assertEquals("B", card.active)
        assertEquals(2, card.calls.size)
    }

    @Test
    fun `a failed switch goes back to the previous profile`() {
        // Every try of the one switch fails, and the card is left without an active profile
        card.busyAnswers = 3
        card.dropsActiveOnFailure = true
        assertEquals(AutomationException.SWITCH_FAILED, run(AutomationCommand.Action.SWITCH, "B"))
        assertEquals("A", card.active)
        assertEquals("A", context.profileStore.snapshot.active?.name)
    }

    @Test
    fun `the active profile is never deleted`() {
        runBlocking { context.preferenceRepository.automationHeadlessDeleteFlow.updatePreference(true) }
        assertEquals(AutomationException.PROFILE_ACTIVE, run(AutomationCommand.Action.DELETE, "A", confirmed = true))
        assertTrue(card.calls.isEmpty())
    }

    @Test
    fun `the last profile is never deleted`() {
        runBlocking { context.preferenceRepository.automationHeadlessDeleteFlow.updatePreference(true) }
        card.profiles = card.profiles.take(1).map { it.copy(state = LocalProfileInfo.State.Disabled) }
        assertEquals(AutomationException.LAST_PROFILE, run(AutomationCommand.Action.DELETE, "A", confirmed = true))
        assertTrue(card.calls.isEmpty())
    }

    @Test
    fun `deleting needs a confirmation unless allowed otherwise`() {
        assertEquals(AutomationException.WAITING_CONFIRMATION, run(AutomationCommand.Action.DELETE, "B"))
        assertTrue(card.calls.isEmpty())
        assertEquals(DeleteConfirmActivity::class.java.name, shadowOf(context).nextStartedActivity.component?.className)

        assertNull(run(AutomationCommand.Action.DELETE, "B", confirmed = true))
        assertEquals(listOf("delete 1"), card.calls)

        runBlocking { context.preferenceRepository.automationHeadlessDeleteFlow.updatePreference(true) }
        assertNull(run(AutomationCommand.Action.DELETE, "C"))
        assertEquals("A", card.active)
    }

    private val replace = AutomationCommand(AutomationCommand.Action.REPLACE, code = "LPA:1\$smdp.example.com\$CODE")

    @Test
    fun `replacing the only profile deletes it last`() {
        card.profiles = card.profiles.take(1)
        assertNull(run(replace, inService = "09"))
        assertEquals(listOf("download", "enable 9", "delete 0"), card.calls)
        assertEquals("New", card.active)
        assertEquals(listOf("New"), context.profileStore.snapshot.profiles.map { it.name })
    }

    @Test
    fun `the last download can be picked without knowing its ICCID`() {
        assertNull(run(replace.copy(action = AutomationCommand.Action.ADD_FROM_CODE)))
        assertEquals("A", card.active)
        assertNull(run(AutomationCommand.Action.SWITCH, "newest"))
        assertEquals("New", card.active)
    }

    @Test
    fun `replacing leaves the other profiles alone`() {
        assertNull(run(replace, inService = "09"))
        assertEquals(listOf("B", "C", "New"), card.profiles.map { it.name })
    }

    @Test
    fun `replacing keeps the old profile if the download fails`() {
        card.refusesDownload = true
        assertEquals(AutomationException.DOWNLOAD_FAILED, run(replace, inService = "09"))
        assertEquals(listOf("download"), card.calls)
        assertEquals("A", card.active)
    }

    @Test
    fun `replacing keeps the old profile if the switch fails`() {
        card.busyAnswers = 3
        card.dropsActiveOnFailure = true
        assertEquals(AutomationException.SWITCH_FAILED, run(replace, inService = "09"))
        assertEquals("A", card.active)
        assertTrue(card.calls.none { it.startsWith("delete") })
    }

    @Test
    fun `replacing goes back to the old profile if only that one has a network`() {
        assertEquals(AutomationException.NEW_NO_SERVICE, run(replace, inService = "0"))
        assertEquals("A", card.active)
        assertEquals(4, card.profiles.size)
    }

    @Test
    fun `replacing keeps both profiles if neither has a network`() {
        assertEquals(AutomationException.NEW_NO_SERVICE, run(replace, inService = ""))
        assertEquals("New", card.active)
        assertEquals(4, card.profiles.size)
    }

    @Test
    fun `replacing asks before deleting if told to`() {
        runBlocking {
            context.preferenceRepository.automationReplaceConfirmFlow.updatePreference(true)
            // Meant for plain deletes, and must not override the more careful setting
            context.preferenceRepository.automationHeadlessDeleteFlow.updatePreference(true)
        }
        assertEquals(AutomationException.WAITING_CONFIRMATION, run(replace, inService = "09"))
        assertEquals("New", card.active)
        assertEquals(4, card.profiles.size)
        val dialog = shadowOf(context).nextStartedActivity
        assertEquals("8962010000000000000", dialog.getStringExtra(AutomationCommand.EXTRA_ICCID))
    }

    @Test
    fun `a switch is recorded as an event`() {
        assertNull(run(AutomationCommand.Action.SWITCH, "B"))
        val events = context.getSharedPreferences("events", 0).getString("events", "")!!
        assertTrue(events, events.contains("SWITCHED") && events.contains("\"event_iccid\":\"8962010000000000001\""))
    }
}
