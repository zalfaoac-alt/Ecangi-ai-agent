package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationRequestTest {
    @Test fun translationAsksAreRecognised() {
        listOf("ترجم السيره الذاتيه الى الانجليزيه", "translate my CV into English", "traduis ce texte en arabe",
            "أريد ترجمة هذا الملف إلى الإنجليزية").forEach { assertTrue(it, TranslationRequest.isRequest(it)) }
    }

    @Test fun otherQuestionsAreNot() {
        listOf("ما هي فرص العمل في لبنان؟", "open the camera").forEach {
            assertFalse(it, TranslationRequest.isRequest(it)) }
    }

    @Test fun theTargetLanguageIsRead() {
        assertEquals("en", TranslationRequest.target("ترجم السيره الذاتيه الى الانجليزيه"))
        assertEquals("fr", TranslationRequest.target("Traduis en français : hello"))
        assertEquals("ar", TranslationRequest.target("translate this into Arabic"))
        assertNull(TranslationRequest.target("translate this"))
    }

    @Test fun anEchoedOriginalIsSentBackForTranslation() {
        val echoed = "إليك الترجمة: «نعتذر عن التأخير في تسليم الشحنة بسبب إضراب العمال في المرفأ»"
        assertNotNull(TranslationRequest.review("ترجم إلى الإنجليزية", echoed))
        assertNull(TranslationRequest.review("ترجم إلى الإنجليزية",
            "إليك الترجمة: We apologise for the delay in delivering the shipment due to the dock workers' strike."))
        assertNull(TranslationRequest.review("translate this", "نص عربي"))
    }

    @Test fun anEnvelopeIsReadForItsAnswer() {
        val raw = "{\"mode\":\"chat\",\"answer\":\"Voici : La réunion est déplacée à jeudi à 10 h.\",\"citations\":[]}"
        assertNull(TranslationRequest.review("Traduis en français", raw))
    }

    @Test fun questionsAboutTranslationsAreNotOrders() {
        listOf("متى صدرت أول ترجمة للإنجيل بالعربية؟", "translational research funding 2025").forEach {
            assertFalse(it, TranslationRequest.isRequest(it))
        }
    }

    @Test fun aQuestionAboutATranslationIntoALanguageIsNotAnOrder() {
        assertFalse(TranslationRequest.isRequest("ما هي أفضل ترجمة للقرآن إلى الإنجليزية؟"))
        assertFalse(TranslationRequest.isRequest("quelle est la meilleure traduction en anglais de saudade ?"))
        assertTrue(TranslationRequest.isRequest("ممكن ترجمة هالنص إلى الفرنسية"))
    }
}
