package org.ecangi.agent.iaaa.schedule

import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleReceiptLocalStateTest {
    private fun receipt(tool: String, enabled: Boolean = tool != "cancel_schedule") = JSONObject()
        .put("receipt", "schedule-local-state-v1").put("operation", tool).put("id", "a1")
        .put("delivery_verified", false).put("enabled", enabled)

    @Test fun aGenuineLocalReceiptIsRecognisedForItsOwnToolOnly() {
        assertTrue(ScheduleReceipt.hasLocalState("remind_at", receipt("remind_at")))
        assertFalse(ScheduleReceipt.hasLocalState("schedule_daily", receipt("remind_at")))
        assertFalse(ScheduleReceipt.hasLocalState("remind_at", null))
    }

    @Test fun errorsBlankIdsAndVerifiedDeliveryAreRefused() {
        assertFalse(ScheduleReceipt.hasLocalState("remind_at", receipt("remind_at").put("error", "x")))
        assertFalse(ScheduleReceipt.hasLocalState("remind_at", receipt("remind_at").put("status", "error")))
        assertFalse(ScheduleReceipt.hasLocalState("remind_at", receipt("remind_at").put("id", " ")))
        assertFalse(ScheduleReceipt.hasLocalState("remind_at", receipt("remind_at").put("delivery_verified", true)))
        assertFalse(ScheduleReceipt.hasLocalState("remind_at", receipt("remind_at").put("receipt", "other")))
        assertFalse(ScheduleReceipt.hasLocalState("remind_at", receipt("remind_at", enabled = false)))
    }

    @Test fun cancelNeedsTheSameIdAndADisabledEntry() {
        val args = JSONObject().put("id", "a1")
        assertTrue(ScheduleReceipt.matches("cancel_schedule", receipt("cancel_schedule"), args))
        assertFalse(ScheduleReceipt.matches("cancel_schedule", receipt("cancel_schedule"), JSONObject().put("id", "b")))
        assertFalse(ScheduleReceipt.matches("cancel_schedule", receipt("cancel_schedule", true), args))
        assertFalse(ScheduleReceipt.matches("cancel_schedule", null, args))
        assertFalse(ScheduleReceipt.matches("cancel_schedule", receipt("cancel_schedule"), null))
    }

    @Test fun aDailyReceiptNeverMatchesAReminderToolAndOtherToolsNeverMatch() {
        val daily = receipt("schedule_daily").put("daily", true)
        assertFalse(ScheduleReceipt.matches("remind_at", daily, JSONObject()))
        val notDaily = receipt("schedule_daily").put("daily", false)
        assertFalse(ScheduleReceipt.matches("schedule_daily", notDaily, JSONObject()))
        assertFalse(ScheduleReceipt.matches("unknown_tool", receipt("unknown_tool"), JSONObject()))
    }
}
