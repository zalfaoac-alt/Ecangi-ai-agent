package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.speaking
import org.ecangi.agent.iaaa.schedule.ScheduleStore
import org.junit.Assert.assertTrue
import org.junit.Test

class MissedRemindersDialogTest {
    @Test fun everyMissedReminderIsListedWithItsTimeAndDailyAnswer() {
        val t = missedText(listOf(ScheduleStore.Entry("a", false, "2026-11-28T09:00", "موعد الطبيب",
            lastRun = "2026-11-28T09:00", missed = true),
            ScheduleStore.Entry("b", true, "07:00", "الطقس", lastRun = "2026-11-28T07:00", lastResult = "مشمس",
            missed = true)))
        assertTrue(t.contains("28/11/2026, 9:00 AM — موعد الطبيب")); assertTrue(t.contains("الطقس:\nمشمس"))
    }

    @Test fun aPhoneThatWasOffIsNotCalledABlockedNoticeAndNoCodeIsShown() = speaking("ar") {
        val off = ScheduleStore.Entry("a", true, "07:00", "الطقس", lastRun = "2027-01-04T07:00",
            lastStatus = "missed_phone_off", missed = true)
        assertTrue(missedText(listOf(off)).startsWith("مهام يومية لم تُنفّذ لأن الهاتف كان مطفأً"))
        val blocked = ScheduleStore.Entry("b", false, "2027-01-04T07:00", "موعد", lastRun = "2027-01-04T07:00",
            lastStatus = "not_shown", lastResult = "NOTIFICATIONS_DISABLED", missed = true)
        val both = missedText(listOf(off, blocked))
        assertTrue(both.contains("إشعارات إيجل مقفلة في إعدادات الهاتف"))
        assertTrue(!both.contains("NOTIFICATIONS_DISABLED"))
    }
}
