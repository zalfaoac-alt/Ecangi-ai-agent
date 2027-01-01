package org.ecangi.agent.iaaa.composio

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** A reviewed account remains subject to the current owner policy at every dispatch and retry. */
class AuditDotComposioDispatchTest {
    private class Memory : AccountRules.Persistence {
        var text: String? = null
        override fun read() = text
        override fun write(text: String) { this.text = text }
    }
    private class Fixture(private val firstCode: Int = 200) {
        val account = ComposioClient.Account("ca_fixture", "synthetic")
        var requests = 0
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            requests++
            val code = if (requests == 1) firstCode else 200
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("Synthetic")
                .body((if (code == 200)
                    """{"result_type":"completed","data":{"messages":[]}}""" else "{}").toResponseBody()).build()
        }.build()
        val client = ComposioClient({ "synthetic-key" }, object : ComposioSessionStore {
            override fun read() = "trs_fixture"
            override fun write(id: String?) = Unit
        }, http)
        val review = ComposioClient.Reviewed("trs_fixture", GmailReadSummary.SLUG, "gmail", "Read synthetic mail",
            ComposioGate.Tier.READ_ONLY, AccountRules.visible("gmail", listOf(account)), "v1", false)
        fun exclude() = AccountRules.update(account.id) { it.copy(excluded = true) }
    }
    @After fun clean() = AccountRules.use(Memory())

    @Test fun exclusionAfterReviewPreventsReadDispatch() {
        AccountRules.use(Memory())
        val fixture = Fixture()
        fixture.exclude()
        runCatching { fixture.client.execute(fixture.review, fixture.account.id, JSONObject()) }
        assertEquals("no read transport request for excluded account", 0, fixture.requests)
    }

    @Test fun exclusionAfterApprovalPreventsSendDispatch() {
        AccountRules.use(Memory())
        val fixture = Fixture()
        fixture.exclude()
        runCatching { fixture.client.execute(fixture.review.copy(slug = GmailWriteIntent.SEND_SLUG,
            tier = ComposioGate.Tier.STRICT), fixture.account.id, JSONObject()) }
        assertEquals("no send transport request for excluded account", 0, fixture.requests)
    }

    @Test fun exclusionAfterTransientFailurePreventsTheSecondDispatch() {
        AccountRules.use(Memory())
        val fixture = Fixture(503)
        runCatching {
            fixture.client.execute(fixture.review, fixture.account.id, JSONObject(), mayRetry = {
                fixture.exclude()
                true
            })
        }
        assertEquals("excluded account must not be retried", 1, fixture.requests)
    }
}
