package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CsvRowsTest {
    @Test fun quotesLineBreaksAndEmptyCellsAreKept() =
        assertEquals(listOf(listOf("a", "b, \"c\"\nd", ""), listOf("1", "", "3")),
        CsvRows.of("a,\"b, \"\"c\"\"\nd\",\r\n\n1,,3", 9))

    @Test fun theSeparatorIsTheOneTheFileUses() {
        assertEquals(listOf(listOf("اسم", "سعر"), listOf("قلم, أزرق", "1,5")), CsvRows.of("اسم;سعر\nقلم, أزرق;1,5", 9))
        assertEquals('\t', CsvRows.separator("a\tb\n1\t2"))
        assertEquals(',', CsvRows.separator("one"))
    }

    /** Dot, PRV-05: commas inside quotes are his words, not columns. */
    @Test fun delimiterMustIgnoreQuotedPunctuation() {
        assertEquals(listOf(listOf("A", "red, green, blue"), listOf("B", "one, two, three")),
            CsvRows.of("A;\"red, green, blue\"\nB;\"one, two, three\"", 9))
        assertEquals(listOf(listOf("A", "x, \"y\", z, w\nq, r"), listOf("B", "")),
            CsvRows.of("A;\"x, \"\"y\"\", z, w\nq, r\"\r\nB;", 9))
        assertEquals(';', CsvRows.separator("a;\"1,2,3\"\n b ; \"4,5,6\" "))
    }

    /** Dot, PRV-05: what stands between quotes is shown as it is, spaces too; empty cells and rows of them stay. */
    @Test fun quotedWhitespaceIsDataNotFormatting() {
        assertEquals(listOf(listOf(" exact ", "b")), CsvRows.of("\" exact \", b ", 9))
        assertEquals(listOf(listOf("a", "", ""), listOf("", "", ""), listOf("  ")),
            CsvRows.of("a,,\n,,\n\n\"  \"\n", 9))
    }

    @Test fun aQuoteInsideAWordIsALetter() = assertEquals(listOf(listOf("5\" pipe", "2")), CsvRows.of("5\" pipe,2", 9))

    @Test fun readingStopsAtTheLimit() = assertEquals(2, CsvRows.of("a\nb\nc\nd", 2).size)

    @Test fun carriageReturnRecordsRemainSeparate() {
        assertEquals(listOf(listOf("name","price"), listOf("apple","5")),
            CsvRows.of("name,price\rapple,5\r", 9))
    }

    @Test fun unfinishedQuotedRowIsNotPresentedAsCompleteData() {
        org.junit.Assert.assertTrue(runCatching {
            CsvRows.of("name,price\n\"apple,5", 9)
        }.isFailure)
    }

    @Test fun aTruncatedPreviewKeepsOnlyCompleteRowsAndNeverPretendsTheRemainderIsComplete() {
        val expected = listOf(listOf("name", "price"), listOf("pear", "5"))
        assertEquals(expected, CsvRows.of("name,price\r\npear,5\r\nbanana,7", 9, truncated = true))
        assertEquals(expected, CsvRows.of("name,price\r\npear,5\r\n\"banana,7", 9, truncated = true))
    }
    @Test fun charactersAfterAClosedQuotedFieldMustNotSilentlyRewriteItsValue() {
        val malformed = "name,price\n\"pear\"junk,5"
        assertTrue(runCatching { CsvRows.of(malformed, 9) }.isFailure)
        assertEquals(listOf(listOf("name", "price"), listOf("pear", "5")),
            CsvRows.of("name,price\n\"pear\"  ,5", 9))
    }

}
