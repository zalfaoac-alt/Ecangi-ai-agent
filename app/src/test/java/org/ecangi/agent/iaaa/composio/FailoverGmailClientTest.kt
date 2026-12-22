package org.ecangi.agent.iaaa.composio

import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class FailoverGmailClientTest {
    private var now = 0L
    private var composioCalls = 0
    private val box = FakeMailbox()
    private val sessions = object : ComposioSessionStore {
        override fun read(): String? = null
        override fun write(id: String?) = Unit
    }
    private val dead = OkHttpClient.Builder().addInterceptor { composioCalls++; throw IOException("down") }.build()
    private fun client(key: String = "synthetic-key") = FailoverGmailClient({ key }, sessions, DirectGmail(
        checkNotNull(DirectGmailAccount.of("owner@gmail.com", "abcdefghijklmnop")), box), dead) { now }

    @Test fun whenComposioIsDownGmailIsReadDirectlyWithoutWaitingEachTime() {
        val c = client()
        val review = c.review(GmailReadSummary.SLUG)
        assertEquals(DirectGmail.SESSION, review.session)
        val calls = composioCalls
        assertEquals(review, c.review(GmailReadSummary.SLUG))
        assertEquals(calls, composioCalls)
        c.execute(review, review.accounts.single().id, JSONObject().put("max_results", 2))
        assertEquals("list:null:2:null", box.log.single())
        now = 10 * 60_000L
        c.review(GmailReadSummary.SLUG)
        assertTrue(composioCalls > calls)   // Composio is tried again later
    }

    @Test fun noComposioKeyIsNeeded() {
        assertEquals(DirectGmail.SESSION, client(key = "").review(GmailWriteIntent.SEND_SLUG).session)
        assertEquals(0, composioCalls)
    }

    @Test fun otherAppsAndSelfChecksStillSeeTheFailure() {
        assertThrows(ComposioFailure::class.java) { client().review("GITHUB_LIST_ISSUES") }
        assertThrows(ComposioFailure::class.java) {
            client().review(GmailReadSummary.SLUG, allowSessionChanges = false)
        }
    }

    @Test fun anotherAccountCannotBeUsed() {
        val c = client()
        val review = c.review(GmailWriteIntent.SEND_SLUG)
        assertThrows(ComposioFailure::class.java) { c.execute(review, "ca_other", JSONObject()) }
        assertNull(box.sent)
    }

    @Test fun aComposioReviewIsNeverExecutedDirectly() {
        val c = client()
        val review = c.review(GmailWriteIntent.SEND_SLUG).copy(session = "composio-session")
        assertThrows(ComposioFailure::class.java) { c.execute(review, review.accounts.single().id, JSONObject()) }
        assertNull(box.sent)
    }

    @Test fun gmailIsReportedConnectedAndOtherAppsAreNot() {
        assertEquals(listOf("gmail"), client().toolkits().map { it.slug })
        assertThrows(ComposioFailure::class.java) { client().toolkits("slack") }
    }

    @Test fun filesFollowTheRouteInUse() {
        val c = client()
        val file = GmailAttachmentFiles.Snapshot("a.txt", "a.txt", "text/plain", "hi".toByteArray())
        assertThrows(IOException::class.java) { c.stageReplyFile(file) }
        c.review(GmailWriteIntent.REPLY_SLUG)
        assertTrue(c.stageReplyFile(file).has("direct_token"))
    }
}
