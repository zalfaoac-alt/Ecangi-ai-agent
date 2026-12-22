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
        val alreadyDirect = client().also { it.review(GmailReadSummary.SLUG) }
        assertThrows(ComposioFailure::class.java) {
            alreadyDirect.review(GmailReadSummary.SLUG, allowSessionChanges = false)
        }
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
        val approved = c.review(GmailWriteIntent.REPLY_SLUG)
        val calls = composioCalls
        now = 60 * 60_000L   // he took an hour to approve: the file still never touches Composio
        assertTrue(c.stageReplyFile(file, approved).has("direct_token"))
        assertEquals(approved, c.recheck(approved))
        assertEquals(GmailReadSummary.MESSAGE_SLUG, c.recheck(approved, GmailReadSummary.MESSAGE_SLUG).slug)
        assertEquals(calls, composioCalls)
        // And the other way: approved for Composio, never staged for the direct route.
        c.review(GmailWriteIntent.REPLY_SLUG)
        val composio = approved.copy(session = "composio-session")
        assertThrows(IOException::class.java) { c.stageReplyFile(file, composio) }
        assertThrows(ComposioFailure::class.java) { c.recheck(composio) }
    }
}
