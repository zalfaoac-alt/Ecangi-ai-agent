package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatSuggestionsTest {
    private val long = "x".repeat(200)

    @Test fun parsesCleanQuestions() {
        val raw = "1. ما هي رواتب المهندسين؟\n- كيف أقدّم على الوظيفة؟\n• \"Which cities pay best?\"\nNONE\n4) " +
            "extra one\n"
        assertEquals(listOf("ما هي رواتب المهندسين؟", "كيف أقدّم على الوظيفة؟", "Which cities pay best?"),
            ChatSuggestions.parse(raw, "q"))
    }

    @Test fun notForCommandsTranslationsOrShortAnswers() {
        assertTrue(ChatSuggestions.wanted("ما هي أفضل الوظائف في لبنان؟", long))
        assertFalse(ChatSuggestions.wanted("ترجم هذا النص إلى الإنجليزية", long))
        assertFalse(ChatSuggestions.wanted("مرحبا", "أهلاً"))
        assertFalse(ChatSuggestions.wanted("سؤال", "⚠️ $long"))
    }

    @Test fun chipsNeverAskForActions() {
        val raw = "أرسل واتساب لأحمد\nذكرني بكرا الساعة 9\nاحذف ذاكرتي\nما هي الرواتب في دبي؟"
        assertEquals(listOf("ما هي الرواتب في دبي؟"), ChatSuggestions.parse(raw, "q"))
        assertFalse(ChatSuggestions.wanted("ذكرني بكرا الساعة 9 بالدوا", long))
        assertEquals(listOf("كم سعر تذكرة الطيران؟", "How much should I save monthly?"),
            ChatSuggestions.parse("كم سعر تذكرة الطيران؟\nHow much should I save monthly?", "q"))
    }
}
