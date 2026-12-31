package org.ecangi.agent.iaaa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuietHoursTest {
    private fun minute(hour: Int, min: Int = 0) = hour * 60 + min

    @Test fun aWindowThatCrossesMidnightCoversBothSides() {
        assertTrue(QuietHours.inWindow(minute(23), 22, 7))
        assertTrue(QuietHours.inWindow(minute(3), 22, 7))
        assertTrue(QuietHours.inWindow(minute(22), 22, 7))
        assertFalse(QuietHours.inWindow(minute(7), 22, 7))
        assertFalse(QuietHours.inWindow(minute(12), 22, 7))
    }

    @Test fun aWindowInsideOneDayIsHalfOpen() {
        assertTrue(QuietHours.inWindow(minute(0), 0, 8))
        assertTrue(QuietHours.inWindow(minute(7, 59), 0, 8))
        assertFalse(QuietHours.inWindow(minute(8), 0, 8))
    }

    @Test fun anOutOfRangeMinuteIsWrappedIntoTheDay() {
        assertTrue(QuietHours.inWindow(minute(24) + minute(2), 22, 7))
        assertTrue(QuietHours.inWindow(-minute(1), 22, 7))
    }

    @Test fun offNeverSilencesAnything() {
        for (m in listOf(0, minute(3), minute(23))) assertFalse(QuietHours.quietAt(0, m))
        assertFalse(QuietHours.quietAt(99, minute(3)))
    }

    @Test fun eachTapMovesToTheNextPresetAndTheLastReturnsToOff() {
        assertEquals(listOf(1, 2, 3, 0), (0..3).map { QuietHours.next(it) })
        assertEquals(1, QuietHours.next(-5))
    }

    @Test fun theTitleNamesTheChoiceInTheOwnersLanguage() {
        assertEquals("ساعات الهدوء: متوقفة", QuietHours.title("ar", 0))
        assertEquals("Quiet hours: 10:00 PM – 7:00 AM", QuietHours.title("en", 1))
        assertEquals("Heures calmes: 11:00 PM – 6:00 AM", QuietHours.title("fr", 2))
        assertEquals("Quiet hours: off", QuietHours.title("en", 42))
    }

    @Test fun theSilentTwinIsAnotherChannelOfTheSameKind() {
        assertEquals("eagle_long_tasks_quiet", QuietHours.twin("eagle_long_tasks"))
    }
}
