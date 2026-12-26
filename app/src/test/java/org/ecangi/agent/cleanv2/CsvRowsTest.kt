package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Test

class CsvRowsTest {
    @Test fun quotesLineBreaksAndEmptyCellsAreKept() =
        assertEquals(listOf(listOf("a", "b, \"c\"\nd", ""), listOf("1", "", "3")), CsvRows.of("a,\"b, \"\"c\"\"\nd\",\r\n\n1,,3", 9))

    @Test fun theSeparatorIsTheOneTheFileUses() {
        assertEquals(listOf(listOf("اسم", "سعر"), listOf("قلم, أزرق", "1,5")), CsvRows.of("اسم;سعر\nقلم, أزرق;1,5", 9))
        assertEquals('\t', CsvRows.separator("a\tb\n1\t2"))
        assertEquals(',', CsvRows.separator("one"))
    }

    @Test fun readingStopsAtTheLimit() = assertEquals(2, CsvRows.of("a\nb\nc\nd", 2).size)
}
