package org.ecangi.agent.iaaa.cognitive

import org.junit.Assert.*
import org.junit.Test

class AnswerQualityTest {
    private fun env(answer: String) = org.json.JSONObject().put("mode", "chat").put("answer", answer).put("citations",
        org.json.JSONArray()).toString()

    @Test fun aLineLimitAndAClosingOfferAreCaught() {
        val p = AnswerQuality.problems("اشرحلي بسطرين", "سطر 1.\nسطر 2.\nسطر 3.\nهل تريد مني أن أشرح أكثر؟")
        assertEquals(2, p.size); assertTrue(p[0].contains("at most 2")); assertTrue(p[1].contains("closing offer"))
    }

    @Test fun aRequestedTableMustBeATable() {
        assertTrue(AnswerQuality.problems("بجدول", "| a | b |\n|---|---|\n| 1 | 2 |").isEmpty())
        assertTrue(AnswerQuality.problems("بجدول", "a b c").single().contains("table"))
    }

    @Test fun stepsListsSentencesAndWords() {
        assertTrue(AnswerQuality.problems("step by step please", "1. Open.\n2. Tap.\n3. Done.").isEmpty())
        assertFalse(AnswerQuality.problems("step by step please", "Open it and tap.").isEmpty())
        assertTrue(AnswerQuality.problems("Explain in one sentence",
            "It is a thing. It does stuff [1].").single().contains("sentence"))
        assertTrue(AnswerQuality.problems("in 10 words",
            (1..20).joinToString(" ") { "word$it" }).single().contains("words"))
        // small tolerance
        assertTrue(AnswerQuality.problems("in 10 words", (1..11).joinToString(" ") { "word$it" }).isEmpty())
    }

    @Test fun anOrdinaryAnswerIsLeftAlone() {
        assertNull(AnswerQuality.review("ما هي عاصمة فرنسا؟", env("باريس [1].")))
        // other checks handle bad envelopes
        assertNull(AnswerQuality.review("بجدول", "not json"))
    }

    @Test fun theRevisionKeepsFactsAndCitations() {
        val r = AnswerQuality.review("Explain DNS in 2 lines", env("a\nb\nc\nd"))!!
        assertTrue(r.contains("at most 2 line")); assertTrue(r.contains("every citation marker"));
            assertTrue(r.contains("JSON envelope"))
    }

    @Test fun draftsAndTranslationsMayEndWithAQuestion() {
        assertTrue(AnswerQuality.problems("ترجم: would you like me to call you", "هل تريدني أن أتصل بك؟").isEmpty())
        assertTrue(AnswerQuality.problems("write an email to Sam", "Hi Sam\nLet me know if that works.").isEmpty())
    }

    @Test fun anyValidTableSeparatorCountsAndBulletsDoNot() {
        assertTrue(AnswerQuality.problems("بجدول", "| a | b |\n|:--|-|\n| 1 | 2 |").isEmpty())
        assertFalse(AnswerQuality.problems("بجدول", "- a\n- b").isEmpty())
    }

    @Test fun aResearchAnswerIsNotCutShort() {
        assertTrue(AnswerQuality.problems("Explain DNS in 2 lines", "a\nb\nc", research = true).isEmpty())
    }
}
