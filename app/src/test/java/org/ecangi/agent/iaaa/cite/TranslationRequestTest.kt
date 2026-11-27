package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationRequestTest {
    @Test fun translationAsksAreRecognised() {
        listOf("ترجم السيره الذاتيه الى الانجليزيه", "translate my CV into English", "traduis ce texte en arabe",
            "أريد ترجمة هذا الملف").forEach { assertTrue(it, TranslationRequest.isRequest(it)) }
    }

    @Test fun otherQuestionsAreNot() {
        listOf("ما هي فرص العمل في لبنان؟", "open the camera").forEach { assertFalse(it, TranslationRequest.isRequest(it)) }
    }
}
