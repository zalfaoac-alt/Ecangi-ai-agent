package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CopiedTextTest {
    private fun prose(from: Int, n: Int) = (from until from + n).joinToString(" ") {
        "word" + "abcdefghij"[it % 10] + "abcdefghij"[it / 10 % 10] + "abcdefghij"[it / 100 % 10] }
    private val page = prose(0, 600)

    @Test fun aQuotationIsAllowedAndOneWordMoreIsNot() {
        assertTrue(CopiedText.find("He writes: " + prose(100, CopiedText.PASSAGE) + " and so on.",
            mapOf("p" to page)).isEmpty())
        val found = CopiedText.find("He writes: " + prose(100, CopiedText.PASSAGE + 1) + " and so on.",
            mapOf("p" to page)).single()
        assertEquals(CopiedText.PASSAGE + 1, found.longest)
        assertTrue(found.opening.startsWith("wordaab"))
    }

    @Test fun manyShortPassagesOfOnePageAddUp() {
        fun answer(parts: Int) = (0 until parts).joinToString(" then something else entirely ") { prose(it * 100, 30) }
        assertTrue(CopiedText.find(answer(3), mapOf("p" to page)).isEmpty())
        assertEquals(120, CopiedText.find(answer(4), mapOf("p" to page)).single().words)
        // The same words taken from two different pages are two quotations.
        assertTrue(CopiedText.find(answer(4), mapOf("a" to prose(0, 200), "b" to prose(200, 200))).isEmpty())
    }

    @Test fun lineBreaksMarkersCaseAndVowelMarksDoNotHideACopy() {
        val arabic = (0 until 60).map { "كلمة" + "ابتثجحخدذر"[it % 10] + "سشصضطظعغفق"[it / 10] }
        val said = arabic.mapIndexed { i, w -> if (i % 9 == 0) "$w [1]\n" else w.first() + "\u064E" +
            w.drop(1) }.joinToString(" ")
        assertEquals(60, CopiedText.find(said, mapOf("p" to arabic.joinToString(" "))).single().longest)
        assertEquals(60, CopiedText.find(prose(0, 60).uppercase(), mapOf("p" to page)).single().longest)
    }

    @Test fun ownWordsTranslationsAndShortTextsPass() {
        assertTrue(CopiedText.find((0 until 300).joinToString(" ") { "mine$it" }, mapOf("p" to page)).isEmpty())
        assertTrue(CopiedText.find("", mapOf("p" to page)).isEmpty())
        assertTrue(CopiedText.find(prose(0, 60), mapOf("p" to "", "q" to "too short")).isEmpty())
        assertNull(CopiedText.request(emptyList()))
    }

    @Test fun aPageThatRepeatsOneLineStaysFast() {
        val line = prose(0, 12)
        val began = System.nanoTime()
        CopiedText.find(List(200) { line }.joinToString(" "), mapOf("p" to List(5000) { line }.joinToString(" ")))
        assertTrue((System.nanoTime() - began) / 1_000_000 < 5_000)
    }

    @Test fun theRequestNamesThePageAndLeavesFreeTextsToMeaning() {
        val r = CopiedText.request(CopiedText.find(prose(0, 80), mapOf("page-7" to page)))!!
        assertTrue(r.contains("sourceId page-7: 80 words"))
        assertTrue(r.contains("a law, an official decision"))
    }
}
