package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.speaking
import org.ecangi.agent.iaaa.Formats
import org.junit.Assert.assertEquals
import org.junit.Test

class FormatChoiceTest {
    private val start = Formats.Style()

    @Test fun eachTapMovesToTheNextWayAndComesBack() {
        assertEquals(start, FormatChoice.nextClock(FormatChoice.nextClock(start)))
        var dates = start
        repeat(Formats.Dates.entries.size) { dates = FormatChoice.nextDates(dates) }
        assertEquals(start, dates)
        var numbers = start
        val seen = Formats.Numbers.entries.map { numbers = FormatChoice.nextNumbers(numbers); numbers.numbers }
        assertEquals(Formats.Numbers.entries.toSet(), seen.toSet())
    }

    @Test fun onlyKnownChoicesComeBackFromStorage() {
        assertEquals(start, FormatChoice.valid(null, "OTHER", ""))
        assertEquals(Formats.Style(Formats.Clock.TWENTY_FOUR, Formats.Dates.YEAR_FIRST, Formats.Numbers.SPACE),
            FormatChoice.valid("TWENTY_FOUR", "YEAR_FIRST", "SPACE"))
    }

    @Test fun theMenuShowsAnExampleOfEachWay() = speaking("ar") {
        assertEquals("الوقت: 9:30 PM", FormatChoice.clockTitle(start))
        assertEquals("الوقت: 21:30", FormatChoice.clockTitle(FormatChoice.nextClock(start)))
        assertEquals("الأرقام: 1,250.50", FormatChoice.numbersTitle(start))
        assertEquals("الأرقام: 1.250,50", FormatChoice.numbersTitle(FormatChoice.nextNumbers(start)))
        assertEquals(listOf("كما هو في كل شاشة", "31/12/2026", "2026-12-31", "Dec 31, 2026").map { "التاريخ: $it" },
            Formats.Dates.entries.map { FormatChoice.datesTitle(start.copy(dates = it)) })
    }
}
