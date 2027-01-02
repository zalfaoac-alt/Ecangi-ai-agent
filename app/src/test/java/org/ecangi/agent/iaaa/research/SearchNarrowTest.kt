package org.ecangi.agent.iaaa.research

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchNarrowTest {
    private val today = LocalDate.of(2027, 1, 1)

    @Test fun onlyAPlainSiteNameNarrows() {
        assertEquals("example.org", SearchNarrow.site(" https://www.Example.org/path?q=1 "))
        assertEquals("data.gov.lb", SearchNarrow.site("data.gov.lb"))
        listOf("", "example", "a b.org", "x.org OR site:y.org", "a".repeat(260) + ".org").forEach {
            assertEquals(it, "", SearchNarrow.site(it)) }
    }

    @Test fun onlyARealDayThatHasComeNarrows() {
        assertEquals("2026-05-01", SearchNarrow.since("2026-05-01", today))
        listOf("", "2027-01-02", "May 2026", "2026-13-01").forEach {
            assertEquals(it, "", SearchNarrow.since(it, today)) }
    }

    /** Dot M5-21, M5-22. */
    @Test fun todayIsADayThatHasComeAndTheLongestRealNameIsAName() {
        assertEquals("2027-01-01", SearchNarrow.since("2027-01-01", today))
        val longest = "a".repeat(249) + ".org"
        assertEquals(longest, SearchNarrow.site(longest))
    }
}
