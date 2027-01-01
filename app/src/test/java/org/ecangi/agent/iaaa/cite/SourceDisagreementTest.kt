package org.ecangi.agent.iaaa.cite

import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceDisagreementTest {
    private val mine = "The new harbour bridge carries 41,000 vehicles every working day."
    private val urls = mapOf("a" to "https://www.city.example/bridge", "b" to "https://paper.example/story")

    private fun result(answer: String = "$mine [1]", quote: String = mine) =
        CitedAnswerVerifier.verify(CitedAnswerVerifier.Mode.RESEARCH, true,
        answer, listOf(CitedAnswerVerifier.Citation(1, "a", quote)), { _, _ -> null })
    private fun find(other: String, answer: String = "$mine [1]", quote: String = mine, at: Map<String,
        String> = urls) =
        SourceDisagreement.find(result(answer, quote), mapOf("a" to quote, "b" to "Local news. $other More below."), at)

    @Test fun anotherSiteWithAnotherFigureIsReported() {
        val other = "The new harbour bridge carries 28,500 vehicles every working day."
        val found = find(other).single()
        assertEquals(other, found.sentence)
        assertEquals("b", found.sourceId)
        assertTrue(SourceDisagreement.request(listOf(found))!!.contains("sourceId b: \"$other\""))
    }

    @Test fun agreementAnotherSubjectAndAnotherYearAreNotDisagreements() {
        assertTrue(find("The new harbour bridge carries 41,000 vehicles every working day.").isEmpty())
        assertTrue(find("A ferry from the old quay takes 900 passengers on Sundays.").isEmpty())
        val dated = "In 2021 the new harbour bridge carried 41,000 vehicles every working day."
        assertTrue(find("In 2024 the new harbour bridge carried 52,000 vehicles every working day.", "$dated [1]",
            dated).isEmpty())
        assertEquals(1, find("In 2021 the new harbour bridge carried 52,000 vehicles every working day.", "$dated [1]",
            dated).size)
    }

    @Test fun anAnswerThatAlreadyGivesBothFiguresIsLeftAlone() {
        val other = "The new harbour bridge carries 28,500 vehicles every working day."
        assertTrue(find(other, "$mine [1]\nAnother page says 28,500.").isEmpty())
        assertNull(SourceDisagreement.request(emptyList()))
    }

    @Test fun theSameSiteAndASinglePageAreNotASecondOpinion() {
        val other = "The new harbour bridge carries 28,500 vehicles every working day."
        assertTrue(find(other, at = mapOf("a" to "https://www.city.example/x",
            "b" to "https://city.example/y")).isEmpty())
        assertTrue(SourceDisagreement.find(result(), mapOf("a" to mine), urls).isEmpty())
    }

    @Test fun addressesComeOnlyFromPagesThatWereRead() {
        fun record(name: String, ok: Boolean, out: String) = ToolExecutionRecord("i", name, ok, out)
        assertEquals(mapOf("a" to "https://x.example/"), SourceDisagreement.addresses(listOf(
            record("read_web_page", true, """{"sourceId":"a","url":"https://x.example/"}"""),
            record("read_web_page", false, """{"sourceId":"b","url":"https://y.example/"}"""),
            record("web_search", true, """{"sourceId":"c","url":"https://z.example/"}"""),
            record("read_web_page", true, "not json"))))
    }
}
