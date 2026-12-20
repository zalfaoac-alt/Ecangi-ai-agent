package org.ecangi.agent.iaaa.promises

import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PromiseDueDateTest {
    @Test
    fun fullNamedDatesAgreeWithExactCalendarWithoutSourceClock() {
        val date = LocalDate.of(2026, 12, 22)
        for (evidence in listOf(
            "I will send it on 22 December 2026.",
            "I will send it on December 22, 2026.",
            "Je l'enverrai le 22 décembre 2026.",
            "سأرسل الملف في ٢٢ ديسمبر ٢٠٢٦.",
            "رح ابعتلك الملف بـ ٢٢ كانون الأول ٢٠٢٦."
        )) {
            assertEquals(evidence, date, PromiseDueDate.verify("2026-12-22", evidence, null))
            assertNull(evidence, PromiseDueDate.verify("2026-12-23", evidence, null))
            assertNull(evidence, PromiseDueDate.verify(null, evidence, null))
            assertNull(evidence, PromiseDueDate.identityDate(evidence, Instant.parse("2026-11-01T00:00:00Z")))
        }
    }

    @Test
    fun namedDatesDoNotResolveInvalidCompetingOrIncompleteCalendarEvidence() {
        assertNull(PromiseDueDate.verify("2027-03-01", "I will send it on 29 February 2027.", null))
        assertNull(PromiseDueDate.verify("2026-12-22", "I will send it on 22 December.", null))
        assertNull(PromiseDueDate.verify("2026-12-22", "I will send it on 22 December 2026 or 2026-12-23.", null))
        assertNull(PromiseDueDate.verify("2026-12-22", "I will send it on 22 December 2026 or tomorrow.", null))
        assertNull(PromiseDueDate.verify("2026-12-22", "I will send it on 22 December 2026 or 12/23/2026.", null))
        assertNull(PromiseDueDate.verify("2026-12-22", "I will send it on 22 December 2026 or 32 December 2026.", null))
        assertNull(PromiseDueDate.verify("2026-12-22", "I will send it on 22 December 2026x.", null))
    }

    @Test
    fun nextFridayMeansTheNextOccurrenceInBeirut() {
        val sent = Instant.parse("2026-12-31T22:30:00Z") // Already Friday in Beirut.
        assertEquals(LocalDate.of(2027, 1, 8),
            PromiseDueDate.verify("2027-01-08", "رح ابعتلك العقد الجمعة الجاية.", sent))
        assertNull(PromiseDueDate.verify("2027-01-01", "رح ابعتلك العقد الجمعة الجاية.", sent))
    }

    @Test
    fun leapDayIsValidOnlyWhenSupportedAndDatesNeverDefault() {
        val sent = Instant.parse("2028-02-28T22:10:00Z") // Feb 29 in Beirut.
        assertEquals(LocalDate.of(2028, 3, 1), PromiseDueDate.verify("2028-03-01", "Je l'enverrai demain.", sent))
        assertNull(PromiseDueDate.verify("2027-02-29", "I will send on 2027-02-29.", null))
        assertNull(PromiseDueDate.verify("2028-03-01", "I will send the report.", sent))
    }

    @Test
    fun conflictsUncertainExpressionsAndNeighboringWordsDoNotGroundDates() {
        val sent = Instant.parse("2026-12-30T08:00:00Z")
        assertNull(PromiseDueDate.verify("2026-12-31", "I will send tomorrow or next Friday.", sent))
        assertNull(PromiseDueDate.verify("2026-12-31", "I will send anytomorrow.", sent))
        assertNull(PromiseDueDate.verify("2026-12-31", "I will send soon.", sent))
        assertNull(PromiseDueDate.verify("2026-12-31", "I will send tomorrow or Friday.", sent))
    }
}
