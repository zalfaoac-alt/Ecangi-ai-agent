package org.ecangi.agent.iaaa.composio

import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.screen.StopPermit
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

internal class FakeMailbox : DirectMailbox {
    val log = mutableListOf<String>()
    var sent: DirectMailbox.Outgoing? = null
    var fileBytes = byteArrayOf(1, 2, 3)
    override fun list(query: String?, max: Int, cursor: String?): DirectMailbox.Page {
        log += "list:$query:$max:$cursor"
        return DirectMailbox.Page(JSONArray().put(JSONObject().put("messageId", "18c0000000000001").put("threadId",
            "18c0000000000001").put("labelIds", JSONArray(listOf("INBOX", "UNREAD")))
            .put("internalDate", "1766400000000").put("payload", JSONObject().put("headers",
                JSONArray("""[{"name":"Subject","value":"Hello"}]""")))), "uid-7")
    }
    override fun message(id: String) = JSONObject().put("messageId", id).put("messageText", "body")
    override fun thread(id: String) = DirectMailbox.Page(JSONArray().put(message("18c0000000000001")), "earlier")
    override fun attachment(messageId: String, partId: String, limit: Int) = fileBytes
    override fun send(mail: DirectMailbox.Outgoing, beforeSend: () -> Unit) { beforeSend(); sent = mail }
    override fun check() = Unit
}

class DirectGmailTest {
    private val box = FakeMailbox()
    private val account = checkNotNull(DirectGmailAccount.of("owner@gmail.com", "abcdefghijklmnop"))
    private val gmail = DirectGmail(account, box)

    @Test fun readsKeepTheirTierAndWritesAreAlwaysStrict() {
        listOf(GmailReadSummary.SLUG, GmailReadSummary.MESSAGE_SLUG, GmailReadSummary.THREAD_SLUG).forEach {
            assertEquals(ComposioGate.Tier.READ_ONLY, gmail.reviewed(it).tier)
        }
        listOf(GmailWriteIntent.SEND_SLUG, GmailWriteIntent.REPLY_SLUG, GmailAttachmentRequest.SLUG).forEach {
            assertEquals(ComposioGate.Tier.STRICT, gmail.reviewed(it).tier)
        }
        assertEquals("owner@gmail.com", gmail.reviewed(GmailReadSummary.SLUG).accounts.single().label)
        assertFalse(gmail.supports("GMAIL_DELETE_MESSAGE"))
    }

    @Test fun aListGoesThroughTheExistingReader() {
        val args = JSONObject("""{"max_results":3,"query":"is:unread"}""")
        val data = checkNotNull(gmail.execute(GmailReadSummary.SLUG, args) {}.data)
        assertEquals("list:is:unread:3:null", box.log.single())
        val row = GmailReadSummary.compactData(data).getJSONArray("messages").getJSONObject(0)
        assertEquals("Hello", row.getString("subject"))
        assertEquals(true, row.get("unread"))
        assertEquals("18c0000000000001", row.getString("message_id"))
        assertTrue(GmailReadSummary.compactData(data).getBoolean("more"))
        assertEquals("uid-7", GmailReadSummary.compactData(data, true).getString("promise_next_page"))
    }

    @Test fun exactlyTheApprovedMailIsSent() {
        gmail.execute(GmailWriteIntent.SEND_SLUG, JSONObject("""{"recipient_email":"a@x.com","subject":"S","body":"B",
            "extra_recipients":["b@x.com"],"cc":["c@x.com"],"bcc":["d@x.com"]}""")) {}
        val mail = checkNotNull(box.sent)
        assertEquals(listOf("a@x.com", "b@x.com"), mail.people.to)
        assertEquals(listOf("c@x.com") to listOf("d@x.com"), mail.people.cc to mail.people.bcc)
        assertEquals("S" to "B", mail.subject to mail.body)
        assertNull(mail.file)
    }

    @Test fun aReplyCarriesOnlyTheStagedFileOnce() {
        val file = GmailAttachmentFiles.Snapshot("a.txt", "a.txt", "text/plain", "hi".toByteArray())
        val args = JSONObject("""{"recipient_email":"a@x.com","message_body":"B","thread_id":"18c0000000000001"}""")
            .put("attachment", gmail.stage(file))
        gmail.execute(GmailWriteIntent.REPLY_SLUG, args) {}
        assertEquals("a.txt", box.sent?.file?.name)
        assertEquals("18c0000000000001", box.sent?.threadId)
        box.sent = null
        assertThrows(GmailAttachmentFailure::class.java) { gmail.execute(GmailWriteIntent.REPLY_SLUG, args) {} }
        assertNull(box.sent)
    }

    @Test fun attachmentBytesAreHandedOverOnce() {
        val args = JSONObject("""{"message_id":"m","attachment_id":"p-1"}""")
        val data = gmail.execute(GmailAttachmentRequest.SLUG, args) {}.data
        assertArrayEquals(byteArrayOf(1, 2, 3), gmail.take(data))
        assertThrows(GmailAttachmentFailure::class.java) { gmail.take(data) }
    }

    @Test fun stopPreventsTheWork() {
        assertThrows(IllegalStateException::class.java) {
            gmail.execute(GmailWriteIntent.SEND_SLUG, JSONObject()) { error("stopped") }
        }
        assertNull(box.sent)
    }

    @Test fun aCutConversationIsReported() {
        val args = JSONObject("""{"thread_id":"18c0000000000001"}""")
        val data = gmail.execute(GmailReadSummary.THREAD_SLUG, args) {}.data
        assertTrue(GmailReadSummary.compactThread(checkNotNull(data)).getBoolean("more"))
    }

    @Test fun theOwnersStopIsCheckedInTheSameStepThatStartsTheSend() {
        var stopped = true
        val guarded = DirectGmail(account, box, { { start -> !stopped && start() } })
        val args = JSONObject("""{"recipient_email":"a@x.com","subject":"S","body":"B"}""")
        val e = assertThrows(ComposioFailure::class.java) { guarded.execute(GmailWriteIntent.SEND_SLUG, args) {} }
        assertEquals("failed", e.outcome)   // certain: nothing was sent
        assertNull(box.sent)
        stopped = false
        guarded.execute(GmailWriteIntent.SEND_SLUG, args) {}
        assertEquals("S", box.sent?.subject)
    }

    /** The interruption is left out on purpose: Stop alone must end the old send, even when he resumes at once. */
    @Test fun resumeNeverRevivesASendFromBeforeStop() {
        ScreenPolicy.resume(byOwner = true)
        val waiting = CountDownLatch(1)
        val answered = CountDownLatch(1)
        val slow = object : DirectMailbox by box {
            override fun send(mail: DirectMailbox.Outgoing, beforeSend: () -> Unit) {
                waiting.countDown()
                answered.await(5, TimeUnit.SECONDS)
                box.send(mail, beforeSend)
            }
        }
        val args = JSONObject("""{"recipient_email":"a@x.com","subject":"S","body":"B"}""")
        var failure: Throwable? = null
        val old = Thread { failure = runCatching {
            DirectGmail(account, slow, StopPermit::take).execute(GmailWriteIntent.SEND_SLUG, args) {}
        }.exceptionOrNull() }.apply { start() }
        try {
            assertTrue(waiting.await(5, TimeUnit.SECONDS))   // the mail server has not answered yet
            ScreenPolicy.stopAll(byOwner = true)
            ScreenPolicy.resume(byOwner = true)
            assertFalse(ScreenPolicy.stopped.get())
            answered.countDown()
            old.join(5_000)
            assertEquals("failed", (failure as? ComposioFailure)?.outcome)
            assertNull(box.sent)
            DirectGmail(account, box, StopPermit::take).execute(GmailWriteIntent.SEND_SLUG, args) {}
            assertEquals("S", box.sent?.subject)   // new work after Resume is allowed
        } finally { ScreenPolicy.resume(byOwner = true) }
    }

    @Test fun aThreadThatWasAlreadyStoppedStartsNothing() {
        Thread.currentThread().interrupt()
        assertThrows(InterruptedException::class.java) { gmail.execute(GmailReadSummary.SLUG, JSONObject()) {} }
        assertTrue(box.log.isEmpty())
    }
}
