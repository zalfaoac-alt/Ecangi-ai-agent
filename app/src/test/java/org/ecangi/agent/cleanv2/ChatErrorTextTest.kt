package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.DeepSeekKeyMissing
import org.ecangi.agent.iaaa.GeminiBusy
import org.ecangi.agent.iaaa.GeminiKeyMissing
import org.ecangi.agent.iaaa.GeminiModelUnavailable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class ChatErrorTextTest {
    @Test fun missingGeminiKeyIsNotReportedAsDeepSeek() {
        val text = ChatErrorText.forError(GeminiKeyMissing(), "Analyze the image")
        assertTrue(text.contains("Gemini"))
        assertFalse(text.contains("DeepSeek"))
        assertTrue(ChatErrorText.forError(GeminiKeyMissing(), "حلّل الصورة").contains("Gemini"))
    }

    @Test fun missingDeepSeekKeyNamesDeepSeek() {
        assertEquals("Set your DeepSeek API key in Settings.", ChatErrorText.forError(DeepSeekKeyMissing(), "hello"))
        assertTrue(ChatErrorText.forError(DeepSeekKeyMissing(), "مرحبا").contains("DeepSeek"))
    }

    @Test fun geminiModelAndBusyStatesAreExplained() {
        assertTrue(ChatErrorText.forError(GeminiModelUnavailable("x"), "hi").contains("model unavailable"))
        assertTrue(ChatErrorText.forError(GeminiBusy(503), "bonjour, analyse l'image").contains("occupé"))
        assertTrue(ChatErrorText.forError(IOException("Gemini Vision HTTP 403"), "hi").contains("Gemini rejected"))
        assertTrue(ChatErrorText.forError(IOException("DeepSeek HTTP 401"), "hi").contains("DeepSeek rejected"))
    }

    @Test fun networkFailureUsesConnectionMessage() {
        assertTrue(ChatErrorText.forError(java.net.UnknownHostException("x"), "hi").contains("connection problem"))
    }

    @Test fun unreadableDocumentsGetClearMessages() {
        assertTrue(ChatErrorText.forError(DocumentUnreadable(DocumentUnreadable.Reason.ENCRYPTED), "read it")
            .contains("password-protected"))
        fun of(code: String, reason: String) = DocumentUnreadable.Reason.of(org.json.JSONObject()
            .put("reason", reason).put("error", org.json.JSONObject().put("code", code)))
        assertEquals(DocumentUnreadable.Reason.UNSUPPORTED, of("UNSUPPORTED_FORMAT", "unsupported format: .x"))
        assertEquals(DocumentUnreadable.Reason.TOO_LARGE,
            of("DOCUMENT_READ_FAILED", "read failed: document part too large"))
        assertEquals(DocumentUnreadable.Reason.CORRUPT, of("DOCUMENT_READ_FAILED", "read failed: ZipException"))
        DocumentUnreadable.Reason.entries.forEach {
            assertFalse(ChatErrorText.forError(DocumentUnreadable(it), "read it").contains("unreadable: "))
        }
        assertTrue(ChatErrorText.forError(DocumentUnreadable(DocumentUnreadable.Reason.EMPTY), "اقرأ الملف")
            .contains("فارغ"))
    }

    @Test fun providerFailureShowsItsOwnMessage() {
        val text = "تعذّر الوصول إلى خدمة الذكاء الاصطناعي (مشكلة اتصال)."
        assertEquals(text, ChatErrorText.forError(org.ecangi.agent.iaaa.ProviderFailure.Unavailable(text), "سؤال"))
    }

    @Test fun explicitProviderRefusalIsAttributedInAllThreeUiLanguages() {
        val refusal=org.ecangi.agent.iaaa.provider.CompatibleRefusal(403)
        val en=ChatErrorText.forError(refusal,"hello")
        val ar=ChatErrorText.forError(refusal,"مرحبا")
        val fr=ChatErrorText.forError(refusal,"bonjour, analyse l'image")
        assertTrue(en.contains("provider refused") && en.contains("not an Eagle restriction"))
        assertTrue(ar.contains("المزوّد") && ar.contains("ليس قيداً من إيجل"))
        assertTrue(fr.contains("fournisseur") && fr.contains("pas une restriction"))
        assertFalse(en.contains("DeepSeek"))
    }

    @Test fun callTimeoutIsExplainedNotShownRaw() {
        val text = ChatErrorText.forError(java.io.InterruptedIOException("timeout"), "حلّل الصورة")
        assertTrue(text.contains("وقتاً أطول"))
        assertFalse(text.contains("timeout"))
    }

    @Test fun emptyBalanceAndRateLimitAreNamed() {
        assertTrue(ChatErrorText.forError(IOException("DeepSeek HTTP 402: Insufficient Balance"),
            "سؤال").contains("رصيد DeepSeek"))
        assertTrue(ChatErrorText.forError(IOException("DeepSeek HTTP 429"), "question").contains("usage limit"))
        assertTrue(org.ecangi.agent.iaaa.ProviderErrors.isCredential(
            IOException("DeepSeek HTTP 402: Insufficient Balance")))
    }

    @Test fun geminiQuotaIsNotCalledBusy() {
        assertTrue(ChatErrorText.forError(GeminiBusy(429), "حلّل الصورة").contains("حدّ الاستخدام"))
        assertTrue(ChatErrorText.forError(GeminiBusy(503), "حلّل الصورة").contains("مشغولة"))
    }
}
