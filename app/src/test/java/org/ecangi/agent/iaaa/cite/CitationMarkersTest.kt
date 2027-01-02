package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertEquals
import org.junit.Test

class CitationMarkersTest {
    @Test fun decoratedMarkersBecomePlain() {
        assertEquals("نحو 310 دولارات [7].", CitationMarkers.normalize("نحو 310 دولارات [7 في هذه الفقرة]."))
        assertEquals("771 in Egypt [8].", CitationMarkers.normalize("771 in Egypt [8 in this paragraph]."))
        assertEquals("16 jobs [3][9].", CitationMarkers.normalize("16 jobs [3, 9]."))
        assertEquals("الأجر [4].", CitationMarkers.normalize("الأجر [المصدر 4]."))
        assertEquals("salaire [2][5][6]", CitationMarkers.normalize("salaire [2، 5، 6]"))
    }

    @Test fun plainTextAndPlainMarkersAreUnchanged() {
        listOf("45 jobs [1].", "Array [a, b] stays", "نص بلا مراجع", "[12]").forEach {
            assertEquals(it, CitationMarkers.normalize(it)) }
    }

    /** Free exam B1 and B2, 2 Jan 2027: a number after the last bar made one more column. */
    @Test fun aNumberAfterATableRowGoesIntoItsLastCell() {
        assertEquals("Title [1]\n\n| City | People [2] |\n|---|---|\n| Amman | 4 [3][4] |\n| Beirut | 2 |",
            CitationMarkers.normalize(
                "Title [1]\n\n| City | People | [2]\n|---|---|\n| Amman | 4 | [3, 4] |\n| Beirut | 2 |".replace(
                "[3, 4]", "[3][4]")))
        listOf("| City | Source |\n|---|---|\n| Amman | [2] |\n| Beirut | [3]", "```\n| a | b | [2]\n|---|---|\n```",
            "a | b | [2]",
            "| a | b | [2]\nno table").forEach { assertEquals(it, CitationMarkers.normalize(it)) }
    }
}
