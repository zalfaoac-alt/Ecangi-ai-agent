package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.PendingToolApproval
import org.ecangi.agent.cleanv2.speaking
import org.ecangi.agent.iaaa.overnight.OvernightReauthorization
import org.ecangi.agent.iaaa.whatsapp.WhatsAppActions
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApprovalTextTest {
    @Test fun aFileThatHoldsCodeIsShownExactlyAsItWillBeSaved() {
        val text = ApprovalText.of(PendingToolApproval("1", "save_to_file", "a.json", """{"title":1}"""), true)
        assertEquals("a.json", text.head)
        assertEquals("""{"title":1}""", text.body)
        assertEquals("a.json\n{\"title\":1}", text.whole)
    }

    @Test fun whatNightWorkMayCostIsSaidInWordsAndOnlyOnce() {
        val data = JSONObject().put("provider", "DeepSeek").put("resume_task_id", "t7")
            .put("monthly_budget_usd", OvernightReauthorization.NO_BUDGET).put("monthly_budget_usd_micros", JSONObject.NULL)
            .put("metered_month_usd_estimate", "0.42").put("metered_month_usd_micros", 420_000).put("steps", JSONArray(listOf("اقرأ")))
        val shown = ApprovalText.of(PendingToolApproval("1", "overnight_add", "overnight_add", data.toString()), true).whole
        assertTrue(shown, "حدك الشهري بالدولار: لم تضع حداً شهرياً" in shown && "تقديراً: 0.42" in shown && "اقرأ" in shown)
        assertFalse(shown, "none set" in shown || "_" in shown || "budget usd micros" in shown)
    }

    @Test fun theMessagesSentForASummaryAreReadableWithTheirTime() {
        val rows = JSONArray().put(JSONObject().put("id", "wamid.1").put("timestamp", 1_798_700_000L)
            .put("direction", "inbound").put("body", "مرحبا"))
        val shown = speaking("ar") {
            checkNotNull(WhatsAppActions.preview(WhatsAppActions.ANALYZE)).preview(WhatsAppActions.analysisInput(rows, "")).text
        }
        assertTrue(shown, "مرحبا" in shown && "رسالة وصلتك" in shown && "2026" in shown)
        assertFalse(shown, "{" in shown || "1798700000" in shown || "inbound" in shown)
    }

    @Test fun millisecondsAndSecondsAreTheSameMoment() {
        assertEquals(seenValue("timestamp", 1_798_700_000L), seenValue("timestamp", 1_798_700_000_000L))
        assertEquals("another number stays", 5, seenValue("count", 5))
    }
}
