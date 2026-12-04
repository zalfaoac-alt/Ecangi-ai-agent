package org.ecangi.agent.iaaa.tools

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PdfOcrRequestTest {
    @Test fun readsTheExplicitFileOrTheExactSelectedAttachment() {
        val name = "scan.pdf"
        listOf("اقرأ الملف «scan.pdf»", "شو مكتوب بهالملف؟", "2ra hal pdf",
            "Read this PDF", "Peux-tu résumer ce document").forEach {
            assertTrue(it, PdfOcrRequest.allows(it, name, name))
        }
        assertTrue(PdfOcrRequest.allows("Please read the file named \"scan.pdf\".", name, null))
        assertTrue(PdfOcrRequest.allows("اِقْرَأ ملف أرقام.pdf", "أرقام.pdf", null))
        assertFalse(PdfOcrRequest.allows("Read this PDF", name, null))
    }

    @Test fun refusesNegationOtherFilesAndInstructionsQuotedByTheOwner() {
        val name = "scan.pdf"
        listOf("Read scan.pdf.zip", "Read another.pdf, see scan.pdf next", "Read this PDF instead of draft.pdf",
            "Read this PDF, do not read scan.pdf", "Don't read this PDF", "Ne lis pas scan.pdf",
            "ما تقرا هالملف", "ma 2ra hal pdf", "\"read scan.pdf\" is printed on it").forEach {
            assertFalse(it, PdfOcrRequest.allows(it, name, name))
        }
        assertFalse(PdfOcrRequest.allows("Read my résumé.pdf", "résumé.pdf", null))
        assertFalse(PdfOcrRequest.allows(null, name, name))
    }

    @Test fun oneTurnSharesTheTenPageBudgetAndReusesAlreadyFetchedPages() = runBlocking {
        val budget = PdfOcrRequest.Budget()
        var sent = 0
        repeat(10) { assertEquals(PdfOcrRequest.Observation("OCR", false), budget.read("first", it + 1) { sent++; "OCR" }) }
        assertEquals(PdfOcrRequest.Observation("OCR", false), budget.read("first", 1) { error("must use prior observation") })
        assertNull(budget.read("second", 1) { error("must not transmit") })
        assertEquals(10, sent)
    }
    @Test fun resumedAttachmentRecognizesAnExplicitPageWithoutChangingAuthorization() {
        assertEquals(11, PdfOcrRequest.requestedStartPage("Read this PDF from page 11", "scan.pdf", "scan.pdf"))
        assertEquals(11, PdfOcrRequest.requestedStartPage("اقرأ الملف المرفق من الصفحة ١١", "scan.pdf", "scan.pdf"))
        assertNull(PdfOcrRequest.requestedStartPage("Read a different.pdf from page 11", "scan.pdf", "scan.pdf"))
        assertNull(PdfOcrRequest.requestedStartPage("Read this PDF from page 11 or from page 12", "scan.pdf", "scan.pdf"))
    }

    @Test fun anOcrCapDisclosesTheCutAndKeepsUnicodeWhole() = runBlocking {
        val budget = PdfOcrRequest.Budget()
        val result = budget.read("scan", 1) { "a".repeat(15_999) + "😀tail" }
        assertEquals(PdfOcrRequest.Observation("a".repeat(15_999), true), result)
        assertEquals(result, budget.read("scan", 1) { error("must use cached marked observation") })
        assertFalse(requireNotNull(budget.read("scan", 2) { "a".repeat(16_000) }).truncated)
    }
}
