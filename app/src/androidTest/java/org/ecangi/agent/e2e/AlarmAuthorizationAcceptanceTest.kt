package org.ecangi.agent.e2e

import android.content.ContextWrapper
import android.content.Intent
import android.provider.AlarmClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.phone.PhoneActionTools
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.phone.PendingAlarm
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AlarmAuthorizationAcceptanceTest {
    @org.junit.Before fun noOffer() = PendingAlarm.clear()
    @org.junit.After fun leaveNoOffer() = PendingAlarm.clear()

    /**
     * Owner protocol (Dec 10 2026, replaces the EAG-023 offer flow at the owner's request): an alarm is set on his
     * word, whatever wording he uses, with no confirmation; a scheduled (unattended) run still never sets one.
     */
    @Test fun anAlarmIsSetOnHisWordWithoutAnOfferOrAYes() = runBlocking {
        val sent = mutableListOf<Intent>()
        val context = object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
            override fun startActivity(intent: Intent) { sent.add(Intent(intent)) }
        }
        val alarm = PhoneActionTools(context).all.single { it.definition.name == "set_alarm" }
        val vague = "نبهني بكرا الصبح عشان الدوا"
        val args = JSONObject().put("time", "07:00").put("label", "الدوا")
        fun code(out: String) = JSONObject(out).getJSONObject("error").getString("code")
        withContext(PhoneIntents.Owner(vague) + PhoneIntents.Unattended) { assertEquals("PERMISSION_DENIED", code(alarm.execute(args))) }
        assertTrue("an unattended run sends nothing", sent.isEmpty())
        withContext(PhoneIntents.Owner(vague)) {
            val receipt = JSONObject(alarm.execute(args))
            assertEquals("alarm 7:00", receipt.getString("target"))
            assertTrue(receipt.getBoolean("launch_requested"))
            assertEquals(false, receipt.getBoolean("effect_verified"))
        }
        assertEquals(1, sent.size)
        assertEquals("الدوا", sent.single().getStringExtra(AlarmClock.EXTRA_MESSAGE))
    }

    @Test fun onlyTheAuthorizedClockIntentLeavesTheNativeTool() = runBlocking {
        val sent = mutableListOf<Intent>()
        val context = object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
            override fun startActivity(intent: Intent) { sent.add(Intent(intent)) }
        }
        val alarm = PhoneActionTools(context).all.single { it.definition.name == "set_alarm" }
        val order = "ضع منبهاً الساعة ٧:٣٠ صباحاً"
        val args = JSONObject().put("time", "07:30")
        withContext(PhoneIntents.Owner(order) + PhoneIntents.Unattended) {
            assertEquals("PERMISSION_DENIED", JSONObject(alarm.execute(args)).getJSONObject("error").getString("code"))
        }
        assertTrue(sent.isEmpty())
        withContext(PhoneIntents.Owner(order)) {
            assertEquals("alarm 7:30", JSONObject(alarm.execute(args)).getString("target"))
        }
        val intent = sent.single()
        assertEquals(AlarmClock.ACTION_SET_ALARM, intent.action)
        assertEquals(7, intent.getIntExtra(AlarmClock.EXTRA_HOUR, -1))
        assertEquals(30, intent.getIntExtra(AlarmClock.EXTRA_MINUTES, -1))
        assertEquals("", intent.getStringExtra(AlarmClock.EXTRA_MESSAGE))
    }
    /** One request opens the clock once: a repeated call in the same request sends nothing more. */
    @Test fun oneRequestCannotDispatchASecondAlarm() = runBlocking {
        val sent = mutableListOf<Intent>()
        val context = object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
            override fun startActivity(intent: Intent) { sent.add(Intent(intent)) }
        }
        val alarm = PhoneActionTools(context).all.single { it.definition.name == "set_alarm" }
        val order = "حط منبه الساعة 7:30"
        val args = JSONObject().put("time", "07:30")
        withContext(PhoneIntents.Owner(order)) {
            assertEquals("alarm 7:30", JSONObject(alarm.execute(args)).getString("target"))
            assertEquals("PERMISSION_DENIED", JSONObject(alarm.execute(args)).getJSONObject("error").getString("code"))
        }
        assertEquals(1, sent.size)
    }

    @Test fun aBareYesOrSameRequestCannotDispatchASecondAlarm() = runBlocking {
        val sent = mutableListOf<Intent>()
        val context = object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
            override fun startActivity(intent: Intent) { sent.add(Intent(intent)) }
        }
        val alarm = PhoneActionTools(context).all.single { it.definition.name == "set_alarm" }
        val order = "حط منبه الساعة 7:30"
        val args = JSONObject().put("time", "07:30")
        withContext(PhoneIntents.Owner(order)) {
            val wrong = JSONObject().put("time", "08:30")
            assertEquals("PERMISSION_DENIED", JSONObject(alarm.execute(wrong)).getJSONObject("error").getString("code"))
            assertEquals("alarm 7:30", JSONObject(alarm.execute(args)).getString("target"))
            assertEquals("PERMISSION_DENIED", JSONObject(alarm.execute(args)).getJSONObject("error").getString("code"))
        }
        for (answer in listOf("نعم", "yes", "oui")) {
            withContext(PhoneIntents.Owner(answer, order)) {
                assertEquals("PERMISSION_DENIED", JSONObject(alarm.execute(args)).getJSONObject("error").getString("code"))
            }
        }
        assertEquals(1, sent.size)
        withContext(PhoneIntents.Owner(order)) {
            assertEquals("alarm 7:30", JSONObject(alarm.execute(args)).getString("target"))
        }
        assertEquals(2, sent.size)
    }

    @Test fun affirmativeFollowUpCannotReplayAnAlreadyDispatchedAlarm() = runBlocking {
        val launches = mutableListOf<Intent>()
        val context = object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
            override fun startActivity(intent: Intent) { launches.add(Intent(intent)) }
        }
        val alarm = PhoneActionTools(context).all.single { it.definition.name == "set_alarm" }
        val order = "حط منبه الساعة 7:30"
        fun args() = JSONObject().put("time", "07:30")
        withContext(PhoneIntents.Owner(order)) {
            val result = JSONObject(alarm.execute(args()))
            assertEquals("alarm 7:30", result.getString("target"))
        }
        assertEquals(1, launches.size)
        val observed = mutableListOf<Pair<String, Int>>()
        for (answer in listOf("نعم", "yes", "oui")) {
            withContext(PhoneIntents.Owner(answer, order)) {
                val result = JSONObject(alarm.execute(args()))
                observed += result.optJSONObject("error")?.optString("code").orEmpty() to launches.size
            }
        }
        assertEquals(List(3) { "PERMISSION_DENIED" to 1 }, observed)
        withContext(PhoneIntents.Owner(order)) {
            assertEquals("alarm 7:30", JSONObject(alarm.execute(args())).getString("target"))
        }
        assertEquals(2, launches.size)
    }

}
