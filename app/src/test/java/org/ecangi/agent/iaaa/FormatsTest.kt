package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.Formats.Clock
import org.ecangi.agent.iaaa.Formats.Dates
import org.ecangi.agent.iaaa.Formats.Numbers
import org.ecangi.agent.iaaa.Formats.Style
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

/** LNG-15: the owner's own way of writing times, dates and numbers. */
class FormatsTest {
    private val evening = LocalDateTime.of(2026, 12, 6, 21, 5)
    private fun written(pattern: String, style: Style) = evening.format(Formats.formatter(pattern, style))

    @Test fun theStartValueIsTheOwnersRule() {
        assertEquals("Dec 6, 2026, 9:05 PM", written("MMM d, uuuu, h:mm a", Style()))
        assertEquals("Dec 6, 9:05 PM", written("MMM d, h:mm a", Style()))
        val answer = "عند 9:05 PM السعر 1,250.50"
        assertEquals(answer, Formats.show(answer, Style()))
    }

    @Test fun aChosenClockAndDateHoldOnEveryScreenPattern() {
        val all = Style(Clock.TWENTY_FOUR, Dates.YEAR_FIRST)
        assertEquals("2026-12-06, 21:05", written("MMM d, uuuu, h:mm a", all))
        assertEquals("Sun 2026-12-06, 21:05", written("EEE dd MMM uuuu, h:mm a", all))
        assertEquals("06/12/2026, 9:05 PM", written("d/M/uuuu, h:mm a", Style(dates = Dates.DAY_FIRST)))
        assertEquals("Dec 6, 2026 9:05 PM", written("uuuu-MM-dd h:mm a", Style(dates = Dates.MONTH_NAME)))
    }

    @Test fun timesInAnAnswerFollowTheClock() {
        val day = Style(Clock.TWENTY_FOUR)
        assertEquals("بين 00:15 و12:30 ثم 21:05.", Formats.show("بين 12:15 AM و12:30 PM ثم 9:05 pm.", day))
        assertEquals("النسبة 3:2", Formats.show("النسبة 3:2", day))
    }

    @Test fun numbersInAnAnswerFollowTheSeparators() {
        val french = Style(numbers = Numbers.SPACE)
        assertEquals("السعر \$1\u00A0250\u00A0000,75 ونسبة -2,5%.",
            Formats.show("السعر \$1,250,000.75 ونسبة -2.5%.", french))
        assertEquals("1.250,50 و 3-4,5", Formats.show("1,250.50 و 3-4.5", Style(numbers = Numbers.COMMA)))
    }

    @Test fun whatMustStayExactStaysExact() {
        val changed = Style(Clock.TWENTY_FOUR, Dates.DAY_FIRST, Numbers.COMMA)
        listOf("`a = 1.5`", "```\nprice = 1,250.50\n9:05 PM\n```", "https://x.example/1.5/9", "me2.5@x.example",
            "> he said 9:05 PM and 1,250.50", "26.12.2026", "192.168.1.10", "v1.2", "1, 2, 3").forEach {
            assertEquals(it, Formats.show(it, changed))
        }
    }
}
