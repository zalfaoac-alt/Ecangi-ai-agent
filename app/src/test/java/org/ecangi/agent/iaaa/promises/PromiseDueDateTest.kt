package org.ecangi.agent.iaaa.promises

import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PromiseDueDateTest {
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
