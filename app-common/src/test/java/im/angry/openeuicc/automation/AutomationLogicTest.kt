package im.angry.openeuicc.automation

import android.os.Bundle
import android.telephony.ServiceState
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import im.angry.openeuicc.testutil.MockEuiccChannel
import im.angry.openeuicc.testutil.MockEuiccChannelManager
import im.angry.openeuicc.testutil.TestOpenEuiccApplication
import im.angry.openeuicc.util.CardProfile
import im.angry.openeuicc.util.CardSnapshot
import im.angry.openeuicc.util.ProfileMetadata
import im.angry.openeuicc.util.ProfileStore
import im.angry.openeuicc.util.profileStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSubscriptionManager.SubscriptionInfoBuilder

@RunWith(RobolectricTestRunner::class)
@Config(application = TestOpenEuiccApplication::class)
class AutomationLogicTest {
    private val work = CardProfile("8962010000000000001", "Work", "IM3", true)
    private val travel = CardProfile("8962010000000000002", "Travel", "XL", false)
    private val spare = CardProfile("8962010000000000003", "Spare", "XL", false)
    private val card = CardSnapshot(listOf(work, travel, spare), 100 * 1024)
    private val online = SignalStatus(true, 3)

    @Before
    fun setUp() {
        TestOpenEuiccApplication.mockEuiccChannelManager = MockEuiccChannelManager(MockEuiccChannel(1, 0))
    }

    private fun errorOf(block: () -> Unit) = assertThrows(AutomationException::class.java) { block() }.code

    @Test
    fun `replace takes a valid code or none, and no target`() {
        fun parse(key: String, value: String) =
            AutomationCommand.parse("REPLACE", Bundle().apply { putString(key, value) })
        parse(AutomationCommand.EXTRA_CODE, "LPA:1\$smdp.example.com\$CODE")
        parse(AutomationCommand.EXTRA_CODE, "")
        assertEquals(AutomationException.INVALID_COMMAND, errorOf { parse(AutomationCommand.EXTRA_CODE, "nonsense") })
        // It always deletes the active profile, so a request naming another one must not go through
        assertEquals(AutomationException.INVALID_COMMAND, errorOf { parse(AutomationCommand.EXTRA_TARGET, "2") })
    }

    @Test
    fun `service only counts for the profile it belongs to`() {
        val app = RuntimeEnvironment.getApplication()
        app.profileStore.saveSnapshot(card.copy(logicalSlotId = 0))
        val subscription = SubscriptionInfoBuilder.newBuilder().setId(1).setSimSlotIndex(0)
            .setIccId(work.iccid).buildSubscriptionInfo()
        shadowOf(app.getSystemService(SubscriptionManager::class.java)).setActiveSubscriptionInfos(subscription)
        val tm = app.getSystemService(TelephonyManager::class.java)
        shadowOf(tm).setTelephonyManagerForSubscriptionId(1, tm)
        shadowOf(tm).setServiceState(ServiceState().apply { state = ServiceState.STATE_IN_SERVICE })
        assertTrue(app.hasServiceWith(work.iccid))
        assertFalse(app.hasServiceWith(travel.iccid))
        shadowOf(tm).setServiceState(ServiceState().apply { state = ServiceState.STATE_OUT_OF_SERVICE })
        assertFalse(app.hasServiceWith(work.iccid))
    }

    @Test
    fun `targets resolve by ICCID, position, name and direction`() {
        assertEquals(travel, card.resolve("8962010000000000002"))
        assertEquals(travel, card.resolve("8962010000000000002F"))
        assertEquals(travel, card.resolve("#2"))
        assertEquals(travel, card.resolve(" 2 "))
        assertEquals(travel, card.resolve("tRaVeL"))
        assertEquals(travel, card.resolve("next"))
        assertEquals(spare, card.resolve("prev"))
    }

    @Test
    fun `targets can follow what is on the card`() {
        assertEquals(work, card.resolve("active"))
        assertEquals(spare, card.copy(newestIccid = spare.iccid).resolve("newest"))
        assertEquals(travel, card.copy(profiles = listOf(work, travel)).resolve("inactive"))
    }

    @Test
    fun `targets that follow the card never guess`() {
        // Which of the two inactive ones?
        assertEquals(AutomationException.TARGET_AMBIGUOUS, errorOf { card.resolve("inactive") })
        assertEquals(
            AutomationException.TARGET_NOT_FOUND,
            errorOf { card.copy(profiles = listOf(work)).resolve("inactive") }
        )
        assertEquals(AutomationException.TARGET_NOT_FOUND, errorOf { card.resolve("newest") })
        assertEquals(
            AutomationException.TARGET_NOT_FOUND,
            errorOf { card.copy(newestIccid = "8962010000000000009").resolve("newest") }
        )
    }

    @Test
    fun `targets that are missing or unclear are refused`() {
        listOf("0", "4", "nobody", "8962010000000000009").forEach {
            assertEquals(AutomationException.TARGET_NOT_FOUND, errorOf { card.resolve(it) })
        }
        val twins = card.copy(profiles = listOf(work, travel, spare.copy(name = "travel")))
        assertEquals(AutomationException.TARGET_AMBIGUOUS, errorOf { twins.resolve("Travel") })
        assertEquals(
            AutomationException.TARGET_NOT_FOUND,
            errorOf { card.copy(profiles = listOf(work)).resolve("next") }
        )
    }

    @Test
    fun `commands without what they need are refused`() {
        fun parse(action: String?, vararg extras: Pair<String, String>) =
            AutomationCommand.parse(action, Bundle().apply { extras.forEach { putString(it.first, it.second) } })

        listOf<() -> Unit>(
            { parse(null) },
            { parse("DISABLE", "target" to "1") },
            { parse("DELETE") },
            { parse("SWITCH", "target" to "  ") },
            { parse("RENAME", "target" to "1") },
            { parse("SET_METADATA", "target" to "1") },
            { parse("ADD_FROM_CODE", "activation_code" to "hello") },
        ).forEach { assertEquals(AutomationException.INVALID_COMMAND, errorOf(it)) }

        val command = parse("SET_METADATA", "iccid" to work.iccid, "msisdn" to "0857")
        assertEquals(work.iccid, command.target)
        assertNull("not mentioned means unchanged", command.notes)
        assertEquals(command, AutomationCommand.parse("SET_METADATA", command.toBundle()))
    }

    @Test
    fun `numbers sent as number extras are accepted`() {
        val command = AutomationCommand.parse("SWITCH", Bundle().apply { putInt("target", 2) })
        assertEquals("2", command.target)
    }

    @Test
    fun `an empty or wrong token never matches`() {
        assertFalse(tokenMatches("", ""))
        assertFalse(tokenMatches("secret", null))
        assertFalse(tokenMatches("secret", "Secret"))
        assertTrue(tokenMatches("secret", "secret"))
    }

    @Test
    fun `conditions`() {
        fun check(type: ConditionType, value: String = "", signal: SignalStatus = online) =
            card.satisfies(type, value, signal)
        assertTrue(check(ConditionType.ACTIVE_IS, work.iccid))
        assertFalse(check(ConditionType.ACTIVE_IS, "#2"))
        assertFalse(check(ConditionType.ACTIVE_IS, "nobody"))
        assertTrue(check(ConditionType.EXISTS, "Spare"))
        assertTrue(check(ConditionType.PROVIDER_IS, "im3"))
        assertTrue(check(ConditionType.FREE_AT_LEAST, "3"))
        assertFalse(check(ConditionType.FREE_AT_LEAST, "4"))
        assertFalse(check(ConditionType.FREE_AT_LEAST, "many"))
        assertFalse(check(ConditionType.CARD_FULL))
        assertTrue(card.copy(freeBytes = 1000).isFull)
        assertFalse("0 means the chip does not say", card.copy(freeBytes = 0).isFull)
        assertTrue(check(ConditionType.HAS_SERVICE))
        assertFalse(check(ConditionType.HAS_SERVICE, signal = SignalStatus.UNKNOWN))
    }

    @Test
    fun `missing values are the literal null`() {
        val some = card.outputVariables(ProfileMetadata(msisdn = "0857"), online, "")
        assertEquals("0857", some["active_msisdn"])
        assertEquals("null", some["active_order_id"])
        assertEquals("1", some["active_slot"])
        assertEquals("true", some["active_has_service"])
        assertEquals("3", some["free_slots"])

        val none = CardSnapshot.EMPTY.outputVariables(ProfileMetadata(), SignalStatus.UNKNOWN, "card_unreachable")
        assertEquals("null", none["active_iccid"])
        assertEquals("null", none["active_has_service"])
        assertEquals("0", none["active_slot"])
        assertEquals("card_unreachable", none["last_error"])
        assertEquals(some.keys, none.keys)
    }

    @Test
    fun `metadata and snapshot survive a restart`() {
        val context = RuntimeEnvironment.getApplication()
        ProfileStore(context).apply {
            updateMetadata(work.iccid) { it.copy(msisdn = "+62 857-0000", notes = "a \"b\"\nc") }
            updateMetadata(work.iccid) { it.copy(orderId = " A1 ") }
            saveSnapshot(card.copy(logicalSlotId = 1))
        }
        val restored = ProfileStore(context)
        assertEquals(ProfileMetadata("+628570000", "A1", "a \"b\"\nc"), restored.metadata(work.iccid))
        assertEquals(ProfileMetadata(), restored.metadata(travel.iccid))
        assertEquals(card.copy(logicalSlotId = 1), restored.snapshot)
    }

    @Test
    fun `server answers`() {
        val parse = ServerClient::parseResponse
        val full = parse(
            200, """{"activation_code":"LPA:1${'$'}smdp.example.com${'$'}CODE","confirmation_code":null,
                "iccid":"8962010000000000002F","msisdn":"0857","order_id":17,"extra":[]}"""
        )!!
        assertEquals("smdp.example.com", full.activationCode.address)
        assertEquals("CODE", full.activationCode.matchingId)
        assertNull(full.confirmationCode)
        assertEquals("8962010000000000002", full.iccid)
        assertEquals("17", full.orderId)

        assertNull("still being prepared", parse(202, ""))
        listOf(
            AutomationException.SERVER_UNAUTHORIZED to { parse(401, "") },
            AutomationException.SERVER_REJECTED to { parse(404, """{"message":"none left"}""") },
            AutomationException.SERVER_REJECTED to { parse(302, "") },
            AutomationException.SERVER_BAD_RESPONSE to { parse(200, "<html>") },
            AutomationException.SERVER_BAD_RESPONSE to { parse(200, """{"activation_code":"x"}""") },
        ).forEach { (code, block) -> assertEquals(code, errorOf { block() }) }
        assertTrue(
            assertThrows(AutomationException::class.java) { parse(404, """{"message":"none left"}""") }
                .message!!.endsWith("none left")
        )
    }
}
