package org.ecangi.agent.iaaa.composio

import java.net.SocketTimeoutException
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ComposioReadRetryTest {
    private class Fixture(vararg results: Any) {
        val requests = mutableListOf<String>()
        private val replies = ArrayDeque(results.toList())
        val client = ComposioClient({ "test-fixture" }, object : ComposioSessionStore {
            private var value: String? = "trs_fixture"
            override fun read() = value
            override fun write(id: String?) { value = id }
        }, OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += Buffer().also { request.body?.writeTo(it) }.readUtf8()
            val result = replies.removeFirst()
            if (result is SocketTimeoutException) throw result
            val code = result as Int
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(code).message("Fixture")
                .body((if (code == 200) """{"result_type":"completed","data":{"messages":[]}}""" else "{}")
                    .toResponseBody()).build()
        }.build())
        val reviewed = ComposioClient.Reviewed("trs_fixture", GmailReadSummary.SLUG, "gmail", "Read email",
            ComposioGate.Tier.READ_ONLY, listOf(ComposioClient.Account("ca_fixture", "Test")), "v1", false)

        fun read(review: ComposioClient.Reviewed = reviewed, mayRetry: () -> Boolean = { true }) =
            client.execute(review, "ca_fixture", JSONObject().put("max_results", 3), mayRetry = mayRetry)
    }

    @Test fun gmail503ThenSuccessReturnsRealReceiptAfterOneIdenticalRetry() {
        val fixture = Fixture(503, 200)
        assertEquals(0, fixture.read().data!!.getJSONArray("messages").length())
        assertEquals(2, fixture.requests.size)
        assertEquals(fixture.requests[0], fixture.requests[1])
    }

    @Test fun twoProviderFailuresPreserveTheLastFailureAndDoNotRetryAgain() {
        val fixture = Fixture(502, 503, 200)
        val failure = assertThrows(ComposioFailure::class.java) { fixture.read() }
        assertEquals(ComposioError.PROVIDER, failure.code)
        assertEquals(503, failure.httpStatus)
        assertEquals(2, fixture.requests.size)
    }

    @Test fun aTimeoutCanRetryOnlyAnUnpricedReviewedRead() {
        val read = Fixture(SocketTimeoutException(), 200)
        assertEquals("completed", read.read().resultType)
        assertEquals(2, read.requests.size)
        val write = Fixture(SocketTimeoutException(), 200)
        val review = write.reviewed.copy(slug = "GMAIL_SEND_EMAIL", tier = ComposioGate.Tier.CONFIRM)
        val failure = assertThrows(ComposioFailure::class.java) { write.read(review) }
        assertEquals(ComposioError.NETWORK, failure.code)
        assertEquals(1, write.requests.size)
    }

    @Test fun aReadInAnyConnectedAppIsTriedOnceMoreAndNothingElseIs() {
        fun sent(toolkit: String, slug: String, tier: ComposioGate.Tier = ComposioGate.Tier.READ_ONLY,
            priced: Boolean = false): Int {
            val fixture = Fixture(503, 200)
            runCatching { fixture.read(fixture.reviewed.copy(toolkit = toolkit, slug = slug, tier = tier,
                showsChargeWarning = priced)) }
            return fixture.requests.size
        }
        assertEquals(2, sent("notion", "NOTION_SEARCH_PAGES"))
        assertEquals(2, sent("googlecalendar", "GOOGLECALENDAR_FIND_EVENT"))
        assertEquals("the label says read, the name does not", 1, sent("notion", "NOTION_CREATE_PAGE"))
        assertEquals("unknown to the mail contract", 1, sent("outlook", "OUTLOOK_MOVE_MESSAGE"))
        assertEquals(1, sent("github", "GITHUB_MERGE_A_PULL_REQUEST"))
        assertEquals("it may cost", 1, sent("notion", "NOTION_SEARCH_PAGES", priced = true))
        assertEquals(1, sent("notion", "NOTION_SEARCH_PAGES", ComposioGate.Tier.CONFIRM))
    }

    @Test fun stopBetweenAttemptsPreventsAnySecondDispatch() {
        val fixture = Fixture(503, 200)
        val failure = assertThrows(ComposioFailure::class.java) { fixture.read { false } }
        assertEquals(503, failure.httpStatus)
        assertEquals(1, fixture.requests.size)
    }

    @Test fun auditModeCannotRetryAndThreadReadCanRetry() {
        val audit = Fixture(503, 200)
        assertThrows(ComposioFailure::class.java) {
            audit.client.execute(audit.reviewed, "ca_fixture", JSONObject(), allowSessionChanges = false)
        }
        assertEquals(1, audit.requests.size)
        val thread = Fixture(503, 200)
        assertEquals("completed", thread.read(thread.reviewed.copy(slug = GmailReadSummary.THREAD_SLUG)).resultType)
        assertEquals(2, thread.requests.size)
    }

    @Test fun successAndPermanentBadArgumentsNeverReplay() {
        val success = Fixture(200, 200)
        assertEquals("completed", success.read().resultType)
        assertEquals(1, success.requests.size)
        val rejected = Fixture(400, 200)
        val failure = assertThrows(ComposioFailure::class.java) { rejected.read() }
        assertEquals(400, failure.httpStatus)
        assertEquals(1, rejected.requests.size)
    }
}
