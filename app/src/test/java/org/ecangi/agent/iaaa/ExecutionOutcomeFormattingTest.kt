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
}
