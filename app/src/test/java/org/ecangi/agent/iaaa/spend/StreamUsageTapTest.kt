package org.ecangi.agent.iaaa.spend

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StreamUsageTapTest {
    private val sse = "text/event-stream".toMediaType()
    private val usage = "data: {\"choices\":[],\"usage\":{\"completion_tokens\":5}}"

    @Test fun usageLineIsTheLastDataLineWithUsage() {
        assertEquals("{\"choices\":[],\"usage\":{\"completion_tokens\":5}}",
            StreamUsageTap.usageLine("data: {\"a\":1}\n\n$usage\n\ndata: [DONE]\n"))
        assertNull(StreamUsageTap.usageLine("data: {\"a\":1}\n"))
    }

    @Test fun theReaderSeesEveryByteAndTheEndIsReportedOnce() {
        val ends = mutableListOf<String?>()
        val text = "data: {\"x\":1}\n\n$usage\n\ndata: [DONE]\n\n"
        val tap = StreamUsageTap(text.toResponseBody(sse)) { ends += it }
        assertEquals(text, tap.source().readUtf8())
        tap.close()
        assertEquals(1, ends.size)
        assertEquals(-1L, tap.contentLength())
        assertEquals("event-stream", tap.contentType()?.subtype)
    }

    @Test fun closingBeforeTheEndStillReportsWithoutUsage() {
        val ends = mutableListOf<String?>()
        val tap = StreamUsageTap("data: {\"x\":1}\n\n".toResponseBody(sse)) { ends += it }
        tap.source().readUtf8Line()
        tap.close()
        assertEquals(listOf<String?>(null), ends)
    }

    @Test fun onlyTheNewestBytesAreKept() {
        val ends = mutableListOf<String?>()
        val filler = "data: " + "y".repeat(20_000) + "\n\n"
        val tap = StreamUsageTap((filler + usage + "\n\n").toResponseBody(sse)) { ends += it }
        tap.source().readUtf8()
        assertEquals(listOf<String?>("{\"choices\":[],\"usage\":{\"completion_tokens\":5}}"), ends)
    }
}
