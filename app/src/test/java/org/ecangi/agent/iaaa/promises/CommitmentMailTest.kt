package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.DAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.MAIL
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.NOW
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class CommitmentMailTest {
    private fun message(id: String, kind: PromiseKind, eligible: Boolean = true) = PromiseExtraction.Message(id, kind,
        "Dana", "dana@example.test", "Hello", eligible = eligible, sentAt = Instant.ofEpochMilli(NOW - DAY))

    private fun read(state: CommitmentState, now: Long = NOW, accounts: List<String?> = listOf("box"),
                     scan: suspend (PromiseSweep) -> CommitmentMail.Found) =
        runBlocking { CommitmentMail(scan).read(state, accounts, now) }

    private fun found(whole: Boolean = true) = CommitmentMail.Found(MAIL, 1, whole, false)

    @Test fun thePastIsReadALittleEachRoundUntilItIsDone() {
        val terms = mutableListOf<String>()
        var state = CommitmentState()
        repeat(4) { hour -> state = read(state, NOW + hour * DAY / 24) { terms += it.terms; found() }.state }
        assertTrue(state.mail.values.single().waiting.isEmpty())
        assertEquals("nothing is searched twice", terms.size, terms.toSet().size)
        val oldest = terms.minOf { it.substringAfter("after:").substringBefore(' ').toLong() }
        assertEquals((NOW - 30 * DAY) / 1000, oldest)
    }

    @Test fun aBusyStretchIsSplitAndAFailedOneStays() {
        val busy = read(CommitmentState()) { found(whole = false) }
        assertEquals(SourceOutcome.PARTIAL, busy.report.outcome)
        assertEquals(8, busy.state.mail.values.single().waiting.size)
        val before = CommitmentState()
        val failed = read(before) { error("GMAIL_READ_UNCONFIRMED") }
        assertSame(before, failed.state)
        assertEquals(SourceOutcome.FAILED, failed.report.outcome)
        var calls = 0
        val cut = read(before) { require(++calls != 2) { "cut" }; found() }
        assertEquals("one of five was read", 4, cut.state.mail.values.single().waiting.size)
    }

    @Test fun aReadConversationIsRecognisedUntilItGrows() {
        val messages = listOf(message("message_1", PromiseKind.OWED_BY_OWNER),
            message("message_2", PromiseKind.OWED_TO_OWNER), message("message_3", PromiseKind.OWED_TO_OWNER, false))
        val first = read(CommitmentState()) { it.seen("thread_1", messages); found() }
        val thread = first.threads.first()
        assertEquals(listOf(true, false, null), thread.texts.map { it.mine })
        assertEquals("dana@example.test", thread.party)
        assertEquals(MAIL, thread.account)
        assertEquals(NOW - DAY, thread.texts.first().at)
        val ids = messages.map { it.id }.toSet()
        read(first.state, NOW + DAY / 24) {
            assertTrue(it.known("thread_1", ids))
            assertTrue(!it.known("thread_1", ids + "message_4"))
            assertTrue(!it.known("thread_2", ids))
            found()
        }
    }

    @Test fun oneMailboxFailingDoesNotHideTheOtherAndStopIsStop() {
        val both = read(CommitmentState(), accounts = listOf("box", "broken")) {
            if (it.account == "broken") error("GMAIL_ACCOUNT_CHANGED") else found()
        }
        assertEquals(SourceOutcome.PARTIAL, both.report.outcome)
        assertEquals(1, both.state.mail.size)
        assertThrows(CancellationException::class.java) {
            read(CommitmentState()) { throw CancellationException("stop") }
        }
        assertEquals(SourceOutcome.UNAVAILABLE,
            read(CommitmentState(), accounts = emptyList()) { error("no mailbox may be read") }.report.outcome)
        assertNull(read(CommitmentState(), accounts = listOf(null)) { found() }.threads.firstOrNull())
    }

    @Test fun theOtherRouteIsReadOnlyWhileTheFirstFailsAndNothingIsReadTwice() {
        val messages = listOf(message("message_1", PromiseKind.OWED_BY_OWNER))
        val ids = setOf("message_1")
        val asked = mutableListOf<String?>()
        fun round(state: CommitmentState, now: Long, down: Boolean) = runBlocking {
            CommitmentMail { sweep ->
                asked += sweep.account
                if (down && sweep.account == "box") error("COMPOSIO_DOWN")
                if (!sweep.known("thread_1", ids)) sweep.seen("thread_1", messages)
                found()
            }.read(state, listOf("box"), now) { listOf("ca_direct_1") }
        }
        val down = round(CommitmentState(), NOW, down = true)
        assertEquals(SourceOutcome.OK, down.report.outcome)
        assertEquals(1, down.threads.size)
        asked.clear()
        val back = round(down.state, NOW + DAY / 24, down = false)
        assertEquals("Composio works again: the other route rests", setOf<String?>("box"), asked.toSet())
        assertTrue("what the other route read is not read again", back.threads.isEmpty())
        val dead = runBlocking {
            CommitmentMail { error("NO_NETWORK") }.read(CommitmentState(), listOf("box"), NOW) { listOf("ca_direct_1") }
        }
        assertEquals(SourceOutcome.FAILED, dead.report.outcome)
    }
}
