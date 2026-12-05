package org.ecangi.agent.e2e

import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.phone.PhoneActionTools
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * EAG-023 on a real emulator: the set_alarm dispatch path after an alarm was already handed to the clock.
 * The Intent is intercepted, so no real alarm is created on the device.
 */
@RunWith(AndroidJUnit4::class)
class AuditEag023RepeatAlarmDispatchTest {
    private val tag = "AUDIT_EAG023"

    @Test fun repeatedYesAfterExecutedAlarmIsGated() = runBlocking<Unit> {
        Log.i(tag, "SDK_INT=${Build.VERSION.SDK_INT} release=${Build.VERSION.RELEASE}")
        val sent = mutableListOf<Intent>()
        val context = object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
            override fun startActivity(intent: Intent) { sent.add(Intent(intent)) }
        }
        val alarm = PhoneActionTools(context).all.single { it.definition.name == "set_alarm" }
        val order = "ضع منبهاً الساعة ٧:٣٠ صباحاً"
        val args = JSONObject().put("time", "07:30")
        val wrongTime = JSONObject().put("time", "09:00")

        withContext(PhoneIntents.Owner(order)) {
            assertEquals("alarm 7:30", JSONObject(alarm.execute(args)).getString("opened"))
        }
        assertEquals("the first order must hand exactly one intent to the clock", 1, sent.size)

        // "نعم" after the executed alarm, with a different time: refused, nothing sent
        withContext(PhoneIntents.Owner("نعم", order)) {
            assertEquals("PERMISSION_DENIED", JSONObject(alarm.execute(wrongTime)).getJSONObject("error").getString("code"))
        }
        // "نعم" after an unrelated question: refused, nothing sent
        withContext(PhoneIntents.Owner("نعم", "شو الطقس اليوم؟")) {
            assertEquals("PERMISSION_DENIED", JSONObject(alarm.execute(args)).getJSONObject("error").getString("code"))
        }
        assertEquals("refused repeats must not send any intent", 1, sent.size)

        // Observation only (not asserted): a repeated "نعم" with the SAME time is allowed by the gate.
        withContext(PhoneIntents.Owner("نعم", order)) {
            Log.i(tag, "repeat yes, same time -> " + alarm.execute(args))
        }
        Log.i(tag, "SET_ALARM intents after repeat yes (same time) = ${sent.size}")
    }
}
