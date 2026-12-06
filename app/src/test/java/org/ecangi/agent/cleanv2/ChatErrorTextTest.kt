package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.DeepSeekKeyMissing
import org.ecangi.agent.iaaa.GeminiBusy
import org.ecangi.agent.iaaa.GeminiKeyMissing
import org.ecangi.agent.iaaa.GeminiModelUnavailable
import org.junit.Assert.*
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

    @Test fun accessRefusalWithoutProviderIdentityDoesNotBlameDeepSeekOrPrintRawDetails() {
        val error = IOException("Search service HTTP 403: fixture credential and request trace")
        val messages = listOf(
            ChatErrorText.forError(error, "Please search for the report"),
            ChatErrorText.forError(error, "ابحث عن التقرير"),
            ChatErrorText.forError(error, "Bonjour, recherchez le rapport.")
        )
        assertTrue(messages[0].contains("denied access"))
        assertTrue(messages[1].contains("رفضت الخدمة"))
        assertTrue(messages[2].contains("refusé l’accès"))
        messages.forEach { assertFalse(it.contains("DeepSeek") || it.contains("fixture credential")) }
    }

    @Test fun opaqueErrorsAndNestedProviderMentionsStayOutOfTheChat() {
        assertEquals("The request did not complete. Please try again.",
            ChatErrorText.forError(IllegalStateException("fixture credential"), "Please continue"))
        assertEquals("The service denied access. Check your permissions and try again.",
            ChatErrorText.forError(IOException("Search reply references DeepSeek HTTP 401"), "Please continue"))
    }

    @Test fun networkFailureUsesConnectionMessage() {
        assertTrue(ChatErrorText.forError(java.net.UnknownHostException("x"), "hi").contains("connection problem"))
    }

    @Test fun unreadableDocumentsGetClearMessages() {
        assertTrue(ChatErrorText.forError(DocumentUnreadable(DocumentUnreadable.Reason.ENCRYPTED), "read it")
            .contains("password-protected"))
        assertTrue(ChatErrorText.forError(DocumentUnreadable(DocumentUnreadable.Reason.EMPTY), "اقرأ الملف")
            .contains("فارغ"))
    }

    @Test fun providerFailureShowsItsOwnMessage() {
        val text = "تعذّر الوصول إلى خدمة الذكاء الاصطناعي (مشكلة اتصال)."
        assertEquals(text, ChatErrorText.forError(org.ecangi.agent.iaaa.ProviderFailure.Unavailable(text), "سؤال"))
    }

    @Test fun callTimeoutIsExplainedNotShownRaw() {
        val text = ChatErrorText.forError(java.io.InterruptedIOException("timeout"), "حلّل الصورة")
        assertTrue(text.contains("وقتاً أطول"))
        assertFalse(text.contains("timeout"))
    }

    @Test fun emptyBalanceAndRateLimitAreNamed() {
        assertTrue(ChatErrorText.forError(IOException("DeepSeek HTTP 402: Insufficient Balance"), "سؤال").contains("رصيد DeepSeek"))
        assertTrue(ChatErrorText.forError(IOException("DeepSeek HTTP 429"), "question").contains("usage limit"))
        assertTrue(org.ecangi.agent.iaaa.ProviderErrors.isCredential(IOException("DeepSeek HTTP 402: Insufficient Balance")))
    }

    @Test fun geminiQuotaIsNotCalledBusy() {
        assertTrue(ChatErrorText.forError(GeminiBusy(429), "حلّل الصورة").contains("حدّ الاستخدام"))
        assertTrue(ChatErrorText.forError(GeminiBusy(503), "حلّل الصورة").contains("مشغولة"))
    }
}
