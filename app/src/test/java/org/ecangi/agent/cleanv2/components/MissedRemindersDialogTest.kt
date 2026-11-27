package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.schedule.ScheduleStore
import org.junit.Assert.assertTrue
import org.junit.Test

class MissedRemindersDialogTest {
    @Test fun everyMissedReminderIsListedWithItsTimeAndDailyAnswer() {
        val t = missedText(listOf(ScheduleStore.Entry("a", false, "2026-11-28T09:00", "موعد الطبيب", lastRun = "2026-11-28T09:00", missed = true),
            ScheduleStore.Entry("b", true, "07:00", "الطقس", lastRun = "2026-11-28T07:00", lastResult = "مشمس", missed = true)))
        assertTrue(t.contains("2026-11-28 09:00 — موعد الطبيب")); assertTrue(t.contains("الطقس:\nمشمس"))
    }
}
