package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.schedule.ScheduleReceipt
import org.junit.Assert.assertEquals
import org.junit.Test

class ExecutionOutcomeFormattingTest {
    @Test fun visibleDialerAndMissingDialerNeverClaimACallWasPlaced() {
        val english = { _: String, _: String, en: String -> en }
        assertEquals("The dialer is open; Eagle did not place the call.",
            ExecutionOutcomeFormatting.phoneLine("dial", true, "", english))
        assertEquals("Asked for the dialer but it did not appear; no call was placed.",
            ExecutionOutcomeFormatting.phoneLine("dial", false, "", english))
    }

    @Test fun reminderWordingRetainsTheRecordedMinuteAndOtherDate() {
        val daily = ScheduleReceipt.RecordedReminder("07:30", "UTC")
        val other = ScheduleReceipt.RecordedReminder("2099-01-01T07:30", "UTC")
        assertEquals("07:30", ExecutionOutcomeFormatting.clock(daily))
        assertEquals("07:30 (2099-01-01)", ExecutionOutcomeFormatting.clock(other))
    }

    /** Free exam WR2: the letter he asked for was lost together with the file that could not be saved. */
    @Test fun whatCouldNotBeSavedIsGivenToHimAndTheClaimOfTheMindIsNot() {
        fun saved(output: String, success: Boolean, text: String) = ToolExecutionRecord(
            "c$text", "save_to_file", success, output,
            asked = org.json.JSONObject().put("filename", "letter.txt").put("content", text).toString())
        fun shown(vararg records: ToolExecutionRecord) = ExecutionOutcomeGuard.apply(
            AgentAnswer("I saved your letter.", records.toList(), 1),
            records.toList(), records.toList(), "Write a cover letter", false).text
        val failed = shown(saved("UNAVAILABLE", false, "Dear Sir, I worked at Cedar Freight."))
        org.junit.Assert.assertTrue(failed, failed.startsWith("⚠️") && failed.endsWith(
            "not saved to a file:\n\nDear Sir, I worked at Cedar Freight."))
        org.junit.Assert.assertFalse(failed, "I saved your letter" in failed)
        val denied = shown(saved(org.ecangi.agent.iaaa.governance.ApprovalPolicy.DENIED_BY_OWNER, false, "Dear Sir"))
        org.junit.Assert.assertTrue(denied, "You declined" in denied && denied.endsWith("Dear Sir"))
        val second = shown(saved("UNAVAILABLE", false, "Dear Sir"), saved("""{"saved":true,"filename":"letter.txt","bytes":8,"readBack":true}""", true, "Dear Sir"))
        org.junit.Assert.assertFalse(second, "Dear Sir" in second)
    }
}
