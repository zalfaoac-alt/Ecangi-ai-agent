package org.ecangi.agent.iaaa.composio

import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

/** An account he excludes after a review and before the dispatch is never called, on either route. */
class DirectGmailExclusionDispatchTest {
    private class Memory : AccountRules.Persistence {
        var text: String? = null
        override fun read() = text
        override fun write(text: String) { this.text = text }
    }

    private val account = checkNotNull(DirectGmailAccount.of("owner@gmail.com", "abcdefghijklmnop"))
    private val box = FakeMailbox()
    private val direct = DirectGmail(account, box)
    private val sessions = object : ComposioSessionStore {
        override fun read(): String? = null
        override fun write(id: String?) = Unit
    }
    private val dead = OkHttpClient.Builder().addInterceptor { throw IOException("down") }.build()
    private val send = JSONObject().put("recipient_email", "a@b.test").put("subject", "s").put("body", "b")

    @Before fun fresh() = AccountRules.use(Memory())
    @After fun clean() = AccountRules.use(Memory())

    private fun exclude() = AccountRules.update(account.id) { it.copy(excluded = true) }

    @Test fun anExclusionAfterReviewStopsTheDirectReadAndSend() {
        val read = direct.reviewed(GmailReadSummary.SLUG)
        val write = direct.reviewed(GmailWriteIntent.SEND_SLUG)
        exclude()
        assertThrows(ComposioFailure::class.java) { direct.execute(read.slug, JSONObject(), {}) }
        assertThrows(ComposioFailure::class.java) { direct.execute(write.slug, send, {}) }
        assertTrue(box.log.isEmpty())
        assertNull(box.sent)
    }

    @Test fun theFailoverRouteHonoursAnExclusionMadeBetweenReviewAndDispatch() {
        val client = FailoverGmailClient({ "synthetic-key" }, sessions, direct, dead) { 0L }
        val review = client.review(GmailWriteIntent.SEND_SLUG)
        assertEquals(DirectGmail.SESSION, review.session)
        exclude()
        val failure = assertThrows(ComposioFailure::class.java) {
            client.execute(review, review.accounts.single().id, send)
        }
        assertEquals(ComposioError.NOT_FOUND, failure.code)
        assertNull(box.sent)
    }

    /** He excludes it while the mail is being prepared: the last step before it leaves asks again. */
    @Test fun anExclusionWhileTheMailIsBeingPreparedStillStopsIt() {
        val slow = object : DirectMailbox by box {
            override fun send(mail: DirectMailbox.Outgoing, beforeSend: () -> Unit) {
                exclude()
                box.send(mail, beforeSend)
            }
        }
        val failure = assertThrows(ComposioFailure::class.java) {
            DirectGmail(account, slow).execute(GmailWriteIntent.SEND_SLUG, send) {}
        }
        assertEquals("certain: nothing was sent", "failed", failure.outcome)
        assertNull(box.sent)
    }

    /** An exclusion is not an outage: the next request is not moved to the other route because of it. */
    @Test fun hisExclusionOfAComposioAccountIsNoReasonToSwitchRoutes() {
        var calls = 0
        val counted = OkHttpClient.Builder().addInterceptor { calls++; throw IOException("down") }.build()
        val open = object : ComposioSessionStore {
            override fun read() = "trs_fixture"
            override fun write(id: String?) = Unit
        }
        val client = FailoverGmailClient({ "synthetic-key" }, open, direct, counted) { 0L }
        val mail = ComposioClient.Account("ca_1", "x")
        val review = ComposioClient.Reviewed("trs_fixture", GmailReadSummary.SLUG, "gmail", "Read",
            ComposioGate.Tier.READ_ONLY, AccountRules.visible("gmail", listOf(mail)), "v1", false)
        AccountRules.update("ca_1") { it.copy(excluded = true) }
        assertThrows(ComposioFailure::class.java) { client.execute(review, "ca_1", JSONObject()) }
        assertEquals("nothing left the phone", 0, calls)
        runCatching { client.review(GmailReadSummary.SLUG) }
        assertTrue("Composio is asked first again", calls > 0)
    }

    @Test fun aReviewThatFindsOnlyExcludedAccountsDoesNotGoToTheOtherRoute() {
        val catalog = mapOf(
            "tools" to """{"slug":"${GmailReadSummary.SLUG}","toolkit":{"slug":"gmail"},"version":"1","name":"Read"}""",
            "toolkits" to """{"slug":"gmail","type":"native","toolkit_type":"api","enabled":true}""",
            "connected_accounts" to """{"items":[{"id":"ca_1","user_id":"owner","status":"ACTIVE",""" +
                """"is_disabled":false,"toolkit":{"slug":"gmail"}}]}""")
        val live = OkHttpClient.Builder().addInterceptor { chain ->
            val body = catalog.entries.first { it.key in chain.request().url.pathSegments }.value
            okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(200)
                .message("ok").body(body.toResponseBody()).build()
        }.build()
        AccountRules.visible("gmail", listOf(ComposioClient.Account("ca_1", "x")))
        AccountRules.update("ca_1") { it.copy(excluded = true) }
        val client = FailoverGmailClient({ "synthetic-key" }, sessions, direct, live) { 0L }
        val refused = assertThrows(ComposioFailure::class.java) { client.review(GmailReadSummary.SLUG) }
        assertTrue(refused.byHisChoice)
        assertTrue(box.log.isEmpty())
    }

    /** Dot's audit: Composio gives no address, so both routes are taken for the same mailbox. */
    @Test fun aLimitOnOneRouteHoldsOnTheOtherUntilHeLiftsItThere() {
        val linked = listOf(ComposioClient.Account("ca_1", "x"))
        AccountRules.visible("gmail", linked)
        AccountRules.update("ca_1") { it.copy(excluded = true, kind = AccountRules.Kind.WORK) }
        val client = FailoverGmailClient({ "synthetic-key" }, sessions, direct, dead) { 0L }
        assertThrows("met first while the other is excluded", ComposioFailure::class.java) {
            client.review(GmailReadSummary.SLUG)
        }
        assertTrue(AccountRules.needsApproval(account.id))
        AccountRules.update(account.id) { it.copy(excluded = false) }
        assertEquals(DirectGmail.SESSION, client.review(GmailReadSummary.SLUG).session)
        assertTrue("lifted only there", AccountRules.excluded("ca_1"))
        AccountRules.update("ca_1") { it.copy(excluded = false) }
        AccountRules.update(account.id) { it.copy(excluded = true) }
        assertTrue("and the other way round", AccountRules.visible("gmail", linked).isEmpty())
        assertTrue(box.log.isEmpty())
    }

    @Test fun anAccountThatBecameWorkAfterASilentReviewIsNotUsedWithoutAsking() {
        val client = FailoverGmailClient({ "synthetic-key" }, sessions, direct, dead) { 0L }
        val review = client.review(GmailReadSummary.SLUG)
        AccountRules.update(account.id) { it.copy(kind = AccountRules.Kind.WORK) }
        val refused = assertThrows(ComposioFailure::class.java) {
            client.execute(review.copy(silent = true), account.id, JSONObject())
        }
        assertTrue(refused.byHisChoice)
        assertTrue(box.log.isEmpty())
        client.execute(review, account.id, JSONObject())
        assertEquals("he approved this one", 1, box.log.size)
    }

    @Test fun composioBeingDownNeverMakesAnExcludedMailboxReachable() {
        direct.reviewed(GmailReadSummary.SLUG)
        exclude()
        val client = FailoverGmailClient({ "synthetic-key" }, sessions, direct, dead) { 0L }
        assertThrows(ComposioFailure::class.java) { client.review(GmailReadSummary.SLUG) }
        assertThrows(ComposioFailure::class.java) { client.review(GmailWriteIntent.SEND_SLUG) }
        assertTrue(box.log.isEmpty())
    }
}
