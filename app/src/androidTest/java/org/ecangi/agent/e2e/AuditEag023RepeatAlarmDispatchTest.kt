package org.ecangi.agent.e2e

import android.content.ContextWrapper
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.phone.PhoneActionTools
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * EAG-023 success criteria on a real emulator. The clock Intent is intercepted: no real alarm is created.
 * - A consumed approval must never send a second request, even for "نعم" with the same time.
 * - A new, explicit request for the same time must not be refused by mistake.
 */
@RunWith(AndroidJUnit4::class)
class AuditEag023RepeatAlarmDispatchTest {

    private fun setup(): Pair<MutableList<Intent>, NativeTool> {
        val sent = mutableListOf<Intent>()
        val context = object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
            override fun startActivity(intent: Intent) { sent.add(Intent(intent)) }
        }
        val alarm = PhoneActionTools(context).all.single { it.definition.name == "set_alarm" }
        return sent to alarm
    }

    private val order = "ضع منبهاً الساعة ٧:٣٠ صباحاً"
    private val args = JSONObject().put("time", "07:30")
    private val wrongTime = JSONObject().put("time", "09:00")

    /** Shared first step: one explicit order executes exactly one clock Intent. */
    private suspend fun executeFirstOrder(alarm: NativeTool, sent: List<Intent>) {
        withContext(PhoneIntents.Owner(order)) {
            assertEquals("alarm 7:30", JSONObject(alarm.execute(args)).getString("opened"))
        }
        assertEquals(1, sent.size)
    }

    /** Success criterion A: after the approval is consumed, a repeated "نعم" with the same time sends nothing. */
    @Test fun consumedApprovalRepeatedYesSendsNothing() = runBlocking<Unit> {
        val (sent, alarm) = setup()
        executeFirstOrder(alarm, sent)
        withContext(PhoneIntents.Owner("نعم", order)) {
            assertEquals("PERMISSION_DENIED", JSONObject(alarm.execute(wrongTime)).getJSONObject("error").getString("code"))
        }
        withContext(PhoneIntents.Owner("نعم", "شو الطقس اليوم؟")) {
            assertEquals("PERMISSION_DENIED", JSONObject(alarm.execute(args)).getJSONObject("error").getString("code"))
        }
        withContext(PhoneIntents.Owner("نعم", order)) {
            JSONObject(alarm.execute(args))
        }
        assertEquals("consumed approval: repeated نعم must not send a second alarm", 1, sent.size)
    }

    /** Criterion B: a NEW explicit order for the same time is not refused by mistake (independent of A). */
    @Test fun newExplicitOrderForSameTimeIsNotRefused() = runBlocking<Unit> {
        val (sent, alarm) = setup()
        executeFirstOrder(alarm, sent)
        withContext(PhoneIntents.Owner("حط منبه الساعة ٧:٣٠")) {
            assertEquals("alarm 7:30", JSONObject(alarm.execute(args)).getString("opened"))
        }
        assertEquals("new explicit order for the same time must be sent", 2, sent.size)
    }
}
