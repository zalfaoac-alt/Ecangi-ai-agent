package org.ecangi.agent.iaaa.research

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepResearchPromptsTest {
    @Test fun reportPromptCarriesMethodLearningsAndEnvelope() {
        val p = DeepResearchPrompts.report("ادرس الطاقة الشمسية", listOf(
            DeepResearchEngine.Learning("Solar 1,081 MW", "id-1", "https://x.org",
            "capacity reached 1,081 MW in 2024")))
        assertTrue(p.contains("Verified learnings"))
        assertTrue(p.contains("sourceId: id-1"))
        assertTrue(p.contains("Mark every conclusion that no page states as an inference"))
        assertTrue("PAGE [1] sourceId: id-1" in p)
    }

    @Test fun queryPromptAsksForCounterEvidence() {
        assertTrue(DeepResearchPrompts.queries("q", "q", "",
            listOf("known")).contains("evidence against the obvious answer"))
    }

    @Test fun twoFiguresForOneThingPointAtEachOtherOnce() {
        fun said(id: String, text: String, quote: String) = DeepResearchEngine.Learning(
            text, id, "https://x.org/$id", quote)
        val found = listOf(said("a", "The dam produces power", "produces 100 MW"),
            said("b", "The dam produces power", "produces 250 MW"), said("c", "Bread prices rose", "rose by 7 percent"))
        assertEquals(mapOf(0 to "[L2]", 1 to "[L1]"), DeepResearchPrompts.conflicts(found))
    }

    @Test fun oneLearningMayAnswerSeveralParts() {
        val (found, _) = DeepResearchPrompts.parseExtract("""{"learnings":[
            {"text":"t","sourceId":"s","quote":"q","part":[1,3,3],"measurement":{"unit":"USD"}},{"text":"u","sourceId":"s","quote":"q","part":2},
            {"text":"v","sourceId":"s","quote":"q","part":[]}]}""")
        assertEquals(listOf("t" to 1, "t" to 3, "u" to 2, "v" to 0), found.map { it.text to it.part })
        assertEquals("measured once", 1, found.count { it.measurement != null })
    }

    @Test fun theWriterKnowsWhatOfAPageWasNotRead() {
        val l = DeepResearchEngine.Learning("t", "s", "https://a.example/p", "q", unread =
            "its end, because it is too long")
        assertTrue("not read of this page: its end" in DeepResearchPrompts.report("x", listOf(l)))
        assertTrue("Not read of this page: its end" in DeepResearchPrompts.extract("x", "q", "g",
            listOf(DeepResearchEngine.Page("s", "https://a.example/p", "text", unread = "its end"))))
    }
}
