package org.ecangi.agent.iaaa

import java.net.InetAddress
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebPdfTest {
    private fun fetch(bytes: ByteArray) = runBlocking {
        val http = OkHttpClient.Builder().followRedirects(false).addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .header("Content-Type", WebPdf.TYPE).body(bytes.toResponseBody(WebPdf.TYPE.toMediaType())).build()
        }.build()
        SafePublicPageFetcher(http) { listOf(InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8))) }.fetch(
            "https://example.org/report.pdf")
    }

    /** The words of a real PDF are read on the device (DocumentsAndroidTest); this JVM has no PDF fonts. */
    @Test fun everyPageIsKeptAndAPageWithoutWordsIsNamed() {
        val pages = List(60) { if (it == 1) "  " else "Row $it of the official report" }
        val text = WebPdf.text(ByteArray(3)) { assertEquals(3, it.length()); pages }!!
        assertTrue("Row 0 of" in text && "Row 59 of" in text && text.endsWith("[Pages without readable words: 2]"))
        assertNull(WebPdf.text(ByteArray(3)) { listOf("", " ") })
    }

    @Test fun aDamagedFileIsAFailureAndNoCopyStaysBehind() {
        val page = fetch("not a pdf".toByteArray())
        assertEquals("unreadable_pdf", page.failureReason)
        assertEquals(0, ScratchCopies.folder().listFiles().orEmpty().count { it.name.startsWith("web") })
    }

    /** Dot M5-27, M5-28. */
    @Test fun pagesStandApartAndEveryEmptyOneIsNamed() {
        val text = WebPdf.text(ByteArray(3)) { listOf("One", "", "Three", " ") }!!
        assertEquals("One\n\nThree\n\n[Pages without readable words: 2, 4]", text)
        assertEquals("2, 4", WebPdf.scanned(text))
    }
}
