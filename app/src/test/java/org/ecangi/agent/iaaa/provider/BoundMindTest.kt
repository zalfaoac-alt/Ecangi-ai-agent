package org.ecangi.agent.iaaa.provider

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.ecangi.agent.iaaa.overnight.OvernightAuthorization
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** Approval and connection are one snapshot: a change of mind in between sends nothing. */
class BoundMindTest {
    private val model = checkNotNull(BackupModel.of("One", "https://a.example/v1", "m", "1", "1"))
    private val own = BackupMind(model, "k")
    private var chosen = own.id
    private val bound = BoundMind.of(own) { chosen }
    private val server = MockWebServer().apply { start() }

    @After fun close() = server.shutdown()

    private fun send() {
        server.enqueue(MockResponse().setBody("ok"))
        OkHttpClient.Builder().addNetworkInterceptor(bound.guard()).build()
            .newCall(Request.Builder().url(server.url("/")).post("private facts".toRequestBody()).build())
            .execute().close()
    }

    @Test fun theApprovedMindSendsAndAnotherChoiceStopsTheNextConnection() {
        send()
        assertEquals(1, server.requestCount)
        chosen = "deepseek"
        assertThrows(BoundMind.Changed::class.java) { send() }
        chosen = BackupMind(model, "new key").id
        assertThrows(BoundMind.Changed::class.java) { send() }
        assertEquals(1, server.requestCount)
    }

    @Test fun deepSeekIsBoundTheSameWay() {
        val deepSeek = BoundMind.of(null) { chosen }
        chosen = "deepseek"
        assertEquals("deepseek", deepSeek.idIfCurrent())
        chosen = own.id
        assertEquals("", deepSeek.idIfCurrent())
    }

    /** The task was approved again for the new mind while the old connection was still open: the old one may not send. */
    @Test fun aNewApprovalNeverCoversTheOldConnectionAtNight() {
        val auth = OvernightAuthorization({ chosen }, bound::idIfCurrent, { org.ecangi.agent.iaaa.spend.SpendMeter
            .Status(0, 0, false, null) }, { true })
        assertEquals(own.id, auth.requireAuthorized())
        chosen = "deepseek"
        assertThrows(OvernightAuthorization.Refused::class.java) { auth.requireAuthorized() }
    }
}
