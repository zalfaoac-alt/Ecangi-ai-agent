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
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AlarmAuthorizationAcceptanceTest {
    @Test fun onlyTheAuthorizedClockIntentLeavesTheNativeTool() = runBlocking {
        val sent = mutableListOf<Intent>()
        val context = object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
            override fun startActivity(intent: Intent) { sent.add(Intent(intent)) }
        }
        val alarm = PhoneActionTools(context).all.single { it.definition.name == "set_alarm" }
        val order = "ضع منبهاً الساعة ٧:٣٠ صباحاً"
        val args = JSONObject().put("time", "07:30")
        val wrongTime = JSONObject().put("time", "09:00")
        val wrongLabel = JSONObject().put("time", "07:30").put("label", "اجتماع")
        withContext(PhoneIntents.Owner(order)) {
            assertEquals("PERMISSION_DENIED", JSONObject(alarm.execute(wrongTime)).getJSONObject("error").getString("code"))
            assertEquals("PERMISSION_DENIED", JSONObject(alarm.execute(wrongLabel)).getJSONObject("error").getString("code"))
        }
        withContext(PhoneIntents.Owner("نعم", order)) {
            assertEquals("PERMISSION_DENIED", JSONObject(alarm.execute(wrongTime)).getJSONObject("error").getString("code"))
        }
        withContext(PhoneIntents.Owner(order) + PhoneIntents.Unattended) {
            assertEquals("PERMISSION_DENIED", JSONObject(alarm.execute(args)).getJSONObject("error").getString("code"))
        }
        assertTrue(sent.isEmpty())
        withContext(PhoneIntents.Owner(order)) {
            assertEquals("alarm 7:30", JSONObject(alarm.execute(args)).getString("opened"))
        }
        val intent = sent.single()
        assertEquals(AlarmClock.ACTION_SET_ALARM, intent.action)
        assertEquals(7, intent.getIntExtra(AlarmClock.EXTRA_HOUR, -1))
        assertEquals(30, intent.getIntExtra(AlarmClock.EXTRA_MINUTES, -1))
        assertEquals("", intent.getStringExtra(AlarmClock.EXTRA_MESSAGE))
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
            assertEquals("alarm 7:30", JSONObject(alarm.execute(args)).getString("opened"))
            assertEquals("PERMISSION_DENIED", JSONObject(alarm.execute(args)).getJSONObject("error").getString("code"))
        }
        for (answer in listOf("نعم", "yes", "oui")) {
            withContext(PhoneIntents.Owner(answer, order)) {
                assertEquals("PERMISSION_DENIED", JSONObject(alarm.execute(args)).getJSONObject("error").getString("code"))
            }
        }
        assertEquals(1, sent.size)
        withContext(PhoneIntents.Owner(order)) {
            assertEquals("alarm 7:30", JSONObject(alarm.execute(args)).getString("opened"))
        }
        assertEquals(2, sent.size)
    }
}
