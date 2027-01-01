package org.ecangi.agent.iaaa.schedule

import org.ecangi.agent.cleanv2.speaking
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecurrenceTest {
    private fun at(text: String) = LocalDateTime.parse(text)
    private fun next(rule: String, first: String, after: String) =
        Recurrence.next(rule, at(first), at(after))?.toString()

    @Test fun aRuleIsKeptInOneFormAndANonRuleIsRefused() {
        assertEquals("FREQ=WEEKLY;BYDAY=MO,TH", Recurrence.normal(" rrule:freq=weekly;byday=mo,th; "))
        listOf("", "every day", "FREQ=SOMETIMES", "FREQ=MINUTELY", "FREQ=SECONDLY;INTERVAL=5", "FREQ=DAILY;INTERVAL=0")
            .forEach { assertNull(it, Recurrence.normal(it)) }
    }

    @Test fun theEndOfARuleIsKeptInLocalTime() {
        assertEquals("FREQ=DAILY;UNTIL=20270101T235959", Recurrence.normal("FREQ=DAILY;UNTIL=20270101"))
        assertEquals("FREQ=DAILY;UNTIL=20270101T120000",
            Recurrence.normal("FREQ=DAILY;UNTIL=20270101T100000Z", ZoneId.of("Asia/Beirut")))
    }

    @Test fun theNextOccasionIsAlwaysAfterNowHoweverLongThePhoneWasOff() {
        assertEquals("2027-01-02T09:00", next("FREQ=DAILY", "2027-01-01T09:00", "2027-01-01T09:00"))
        assertEquals("2029-06-15T09:00", next("FREQ=DAILY", "2027-01-01T09:00", "2029-06-14T09:01"))
        assertEquals("2027-01-07T08:30", next("FREQ=WEEKLY;BYDAY=MO,TH", "2027-01-04T08:30", "2027-01-04T08:31"))
        assertEquals("2027-01-01T17:00", next("FREQ=HOURLY;INTERVAL=8", "2027-01-01T01:00", "2027-01-01T09:30"))
    }

    @Test fun theLastDaysOfAMonthAreNotSkipped() {
        assertEquals("2027-02-28T10:00", next("FREQ=MONTHLY", "2027-01-31T10:00", "2027-01-31T10:00"))
        assertEquals("2027-03-31T10:00", next("FREQ=MONTHLY", "2027-01-31T10:00", "2027-02-28T10:00"))
        assertEquals("2027-04-30T10:00", next("FREQ=MONTHLY;BYMONTHDAY=31", "2027-01-31T10:00", "2027-03-31T10:00"))
        assertEquals("2029-02-28T10:00", next("FREQ=YEARLY", "2028-02-29T10:00", "2028-02-29T10:00"))
        assertEquals("2027-02-26T10:00", next("FREQ=MONTHLY;BYDAY=-1FR", "2027-01-29T10:00", "2027-01-29T10:00"))
    }

    @Test fun aRuleEndsAfterItsCountOrItsDay() {
        assertEquals("2027-01-03T09:00", next("FREQ=DAILY;COUNT=3", "2027-01-01T09:00", "2027-01-02T09:00"))
        assertNull(next("FREQ=DAILY;COUNT=3", "2027-01-01T09:00", "2027-01-03T09:00"))
        assertNull(next("FREQ=DAILY;UNTIL=20270102T235959", "2027-01-01T09:00", "2027-01-02T09:00"))
    }

    @Test fun nineInTheMorningStaysNineThroughSummerTime() {
        val beirut = ZoneId.of("Asia/Beirut")
        val first = at("2027-03-27T09:00")
        val second = Recurrence.next("FREQ=DAILY", first, first)!!
        assertEquals("2027-03-28T09:00", second.toString())
        assertEquals("the clocks moved in between", 23L,
            java.time.Duration.between(first.atZone(beirut), second.atZone(beirut)).toHours())
    }

    @Test fun aMondayRuleCannotBeginOnATuesday() {
        assertTrue(Recurrence.begins("FREQ=WEEKLY;BYDAY=MO", at("2027-01-04T09:00")))
        assertFalse(Recurrence.begins("FREQ=WEEKLY;BYDAY=MO", at("2027-01-05T09:00")))
    }

    @Test fun heReadsTheRuleInWords() = speaking("ar") {
        assertEquals("كل يوم", Recurrence.words("FREQ=DAILY"))
        assertEquals("كل 3 أيام · 5 مرات", Recurrence.words("FREQ=DAILY;INTERVAL=3;COUNT=5"))
        assertEquals("كل شهر · حتى 2027-06-01", Recurrence.words("FREQ=MONTHLY;UNTIL=20270601T235959"))
    }
}
