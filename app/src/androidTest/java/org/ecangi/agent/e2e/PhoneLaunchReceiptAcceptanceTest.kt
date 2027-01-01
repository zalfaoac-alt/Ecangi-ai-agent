package org.ecangi.agent.e2e

import android.content.ActivityNotFoundException
import android.content.ContextWrapper
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.phone.PhoneActionTools
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhoneLaunchReceiptAcceptanceTest {
    @Test fun aReturnedStartActivityIsNotProofThatAnyAppAppeared() = runBlocking {
        val sent = mutableListOf<Intent>()
        val context = object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
            override fun startActivity(intent: Intent) { sent.add(Intent(intent)) }
        }
        val cases = listOf(
            "compose_message" to JSONObject().put("channel", "sms").put("text", "Draft only"),
            "dial" to JSONObject().put("number", "+10000000000"),
            "navigate" to JSONObject().put("destination", "Test destination"),
            "find_nearby" to JSONObject().put("what", "pharmacy"),
            "set_alarm" to JSONObject().put("time", "07:30"),
            "set_timer" to JSONObject().put("seconds", 30),
            "add_calendar_event" to JSONObject().put("title", "Test event").put("start", "2050-01-01T09:00")
        )
        for ((name, args) in cases) {
            val tool = PhoneActionTools(context).all.single { it.definition.name == name }
            val receipt = withContext(PhoneIntents.Owner("Owner requests test of $name")) {
                JSONObject(tool.execute(args))
            }
            assertEquals(name, "phone-activity-handoff-v1", receipt.optString("receipt"))
            assertTrue(name, receipt.getBoolean("launch_requested"))
            assertFalse(name, receipt.getBoolean("foreground_confirmed"))
            assertFalse(name, receipt.getBoolean("effect_verified"))
            assertFalse(name, receipt.has("opened"))
        }
        assertEquals(cases.size, sent.size)
    }

    @Test fun unavailableActivityReturnsFailureNotOpened() = runBlocking {
        val context = object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
            override fun startActivity(intent: Intent) { throw ActivityNotFoundException("fixture") }
        }
        val tool = PhoneActionTools(context).all.single { it.definition.name == "dial" }
        val receipt = withContext(PhoneIntents.Owner("Open the dialer")) {
            JSONObject(tool.execute(JSONObject().put("number", "+10000000000")))
        }
        assertFalse(receipt.getBoolean("ok"))
        assertEquals("UNAVAILABLE", receipt.getJSONObject("error").getString("code"))
        assertFalse(receipt.has("opened"))
    }

    @Test fun whatsappPackageSelectionNeverFallsBackToABrowser() = runBlocking {
        val sent = mutableListOf<Intent>()
        val context = object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
            override fun startActivity(intent: Intent) { sent.add(Intent(intent)) }
        }
        val both = setOf("com.whatsapp", "com.whatsapp.w4b")
        val cases = listOf(both to "com.whatsapp", setOf("com.whatsapp.w4b") to "com.whatsapp.w4b",
            emptySet<String>() to null)
        for ((installed, expected) in cases) {
            sent.clear()
            val tool = PhoneActionTools(context) { it in installed }.all.single { it.definition.name == "compose_message" }
            val receipt = withContext(PhoneIntents.Owner("Prepare a WhatsApp draft")) {
                JSONObject(tool.execute(JSONObject().put("channel", "whatsapp").put("text", "Draft only")))
            }
            if (expected == null) {
                assertFalse(receipt.getBoolean("ok"))
                assertEquals("WHATSAPP_NOT_INSTALLED", receipt.getJSONObject("error").getString("code"))
                assertTrue(sent.isEmpty())
            } else {
                assertEquals(1, sent.size)
                assertEquals(expected, sent.single().`package`)
                assertTrue(receipt.getBoolean("launch_requested"))
                assertFalse(receipt.getBoolean("effect_verified"))
                assertFalse(receipt.has("opened"))
            }
        }
    }
    @Test fun auditNeverHandsOffAnIntentOrEntersTheAccessibilityTool() = runBlocking {
        val harness = object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
            override fun startActivity(intent: Intent) { throw AssertionError("Audit launched another app") }
        }
        val purpose = org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary.Session()
        withContext(purpose + PhoneIntents.Owner("fixture owner")) {
            val phone = PhoneActionTools.requestHandoff(harness, Intent(), "fixture", "set_alarm",
                preflight = { throw AssertionError("Audit reached phone preflight") })
            assertEquals("SELFCHECK_EFFECT_BLOCKED", JSONObject(phone).getJSONObject("error").getString("code"))
            val actions = org.ecangi.agent.iaaa.screen.ScreenTools(harness).all
            for (action in actions) {
                val refused = JSONObject(action.execute(JSONObject()))
                assertEquals(action.definition.name, "SELFCHECK_EFFECT_BLOCKED", refused.getJSONObject("error").getString("code"))
            }
        }
    }
}
