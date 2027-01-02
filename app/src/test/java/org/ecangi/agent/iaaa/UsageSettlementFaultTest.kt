package org.ecangi.agent.iaaa

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate

class UsageSettlementFaultTest {
    @get:Rule val tmp = TemporaryFolder()
    @Test fun receivedReplyWithFailedDurableSettlementRemainsUncertainAfterStorageReturns() {
        val dir=tmp.newFolder("meter")
        val held=File(tmp.root,"meter-held")
        val file=File(dir,"usage.json")
        val day=LocalDate.now()
        val prior=UsageLedger.Day(2,30,4,6)
        val ledger=UsageLedger(file)
        ledger.add(day,prior)
        var wire=0
        val client=OkHttpClient.Builder().addInterceptor(ledger).addInterceptor { chain ->
            wire++
            assertFalse(ledger.measuredDay(day).complete)
            assertTrue(dir.renameTo(held))
            dir.writeText("synthetic storage refusal after reply")
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body("""{"usage":{"prompt_tokens":10,"completion_tokens":2}}""".toResponseBody()).build()
        }.build()
        try {
            client.newCall(Request.Builder().url("https://example.invalid").build()).execute().use {
                assertTrue(it.isSuccessful) }
        } finally {
            if(dir.isFile) assertTrue(dir.delete())
            assertTrue(held.renameTo(dir))
        }
        assertEquals(1,wire)
        val reopened=UsageLedger(file).measuredDay(day)
        assertEquals(prior.copy(partial=true),reopened.day)
        assertFalse("cannot claim received-but-unsettled tokens complete",reopened.complete)
    }
}
