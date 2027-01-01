package org.ecangi.agent.iaaa.promises

import org.json.JSONArray
import org.json.JSONObject
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.DAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.NOW
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.TODAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.chat
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.mail
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.row
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.with
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitmentReconcilerTest {
    private val mine = row("a1", due = TODAY.plusDays(2))
    private val theirs = row("b2", PromiseKind.OWED_TO_OWNER)

    private fun answer(id: String, change: String, source: String, quote: String, extra: String = "") =
        """{"changes":[{"id":"$id","change":"$change","sourceId":"$source","quote":"$quote",
            "certainty":"clear"$extra}]}"""

    private fun judged(row: PromiseRecord, thread: SourceThread, answer: String, automatic: Boolean = true) =
        CommitmentReconciler.apply(listOf(row), thread, answer, automatic, NOW).single()

    @Test fun onlyTheSideThatWasWaitingCanCloseIt() {
        val received = mail(mine, "Got the list, thanks.", mine = false)
        val reply = answer("a1", "FULFILLED", "message_later", "Got the list, thanks.")
        val closed = judged(mine, received, reply)
        assertEquals(PromiseStatus.DONE, closed.status)
        assertEquals("message_later", closed.track?.history?.last()?.proof?.messageId)
        assertEquals("the owner did not confirm it", CommitmentGrounding.PROBABLE, closed.track?.grounding)

        val claimed = judged(mine, mail(mine, "I sent the list.", mine = true),
            answer("a1", "FULFILLED", "message_later", "I sent the list."))
        assertEquals(PromiseStatus.OPEN, claimed.status)
        assertEquals(CommitmentStage.FULFILLED, claimed.track?.suggestion?.stage)
    }

    @Test fun withHisPolicyOffEverythingIsAQuestion() {
        val after = judged(mine, mail(mine, "Got the list.", mine = false),
            answer("a1", "FULFILLED", "message_later", "Got the list."), automatic = false)
        assertEquals(PromiseStatus.OPEN, after.status)
        assertEquals("Got the list.", after.track?.suggestion?.proof?.quote)
    }

    @Test fun hisOwnWordToEagleSettlesBothSides() {
        listOf(mine, theirs).forEach { row ->
            val after = judged(row, chat("Dana's list is done."),
                answer(row.id, "FULFILLED", "chat-000001", "Dana's list is done."))
            assertEquals(PromiseStatus.DONE, after.status)
        }
    }

    @Test fun aReplyInventedWordsOldMessagesAndContradictionsChangeNothing() {
        val thread = mail(mine, "Thanks, talk soon.", mine = false)
        assertEquals(mine, judged(mine, thread, """{"changes":[]}"""))
        assertEquals(mine, judged(mine, thread, answer("a1", "FULFILLED", "message_later", "I got everything.")))
        assertEquals(mine, judged(mine, thread, answer("a1", "FULFILLED", "nowhere", "Thanks, talk soon.")))
        val old = mail(mine, "Got the list.", mine = false, at = NOW - 3 * DAY)
        assertEquals(mine, judged(mine, old, answer("a1", "FULFILLED", "message_later", "Got the list.")))
        val both = """{"changes":[{"id":"a1","change":"FULFILLED","sourceId":"message_later","quote":"Thanks"},
            {"id":"a1","change":"CANCELLED","sourceId":"message_later","quote":"Thanks"}]}"""
        assertEquals(mine, judged(mine, thread, both))
    }

    @Test fun aNewDateNeedsItsWordsAndTheWaitingSide() {
        val thread = mail(mine, "Send it on Tuesday instead.", mine = false)
        val named = judged(mine, thread, answer("a1", "NEW_DATE", "message_later", "Send it on Tuesday instead.",
            ""","due":"2026-12-29","dueWords":"on Tuesday""""))
        assertEquals(TODAY.plusDays(5), named.due)
        assertEquals(CommitmentStage.RENEGOTIATED, named.track?.stage)
        val unnamed = judged(mine, thread, answer("a1", "NEW_DATE", "message_later", "Send it on Tuesday instead.",
            ""","due":"2026-12-29","dueWords":"next month""""))
        assertEquals(mine, unnamed)
    }

    @Test fun aDisputeIsAlwaysPutToHimAndTheSameNewsIsNotReadTwice() {
        val thread = mail(theirs, "I never agreed to that.", mine = false)
        val after = judged(theirs, thread, answer("b2", "DISPUTED", "message_later", "I never agreed to that."))
        assertEquals(CommitmentStage.DISPUTED, after.track?.suggestion?.stage)
        assertEquals(theirs.status, after.status)
        val partly = mail(mine, "Got half of it.", mine = false)
        val reply = answer("a1", "PARTIAL", "message_later", "Got half of it.")
        val once = judged(mine, partly, reply)
        assertEquals(CommitmentStage.PARTIAL, once.track?.stage)
        assertEquals(once, judged(once, partly, reply))
    }

    @Test fun aFinishedRoundOfARepeatingOneOpensTheNext() {
        val weekly = mine.with { it.copy(timing = it.timing.copy(repeat = CommitmentRepeat.WEEKLY)) }
        val after = judged(weekly, mail(weekly, "Got this week's list.", mine = false),
            answer("a1", "FULFILLED", "message_later", "Got this week's list."))
        assertEquals(PromiseStatus.OPEN, after.status)
        assertEquals(TODAY.plusDays(9), after.due)
        assertNull(after.track?.suggestion)
    }

    @Test fun mailIsComparedOnlyWithTheSameMailboxAndPerson() {
        val elsewhere = row("c3").copy(sourceAccount = CommitmentReader.digest("gmail:other"))
        val stranger = row("d4").copy(counterpartyAddress = "other@example.test")
        val done = row("e5").copy(status = PromiseStatus.DONE)
        val rows = listOf(mine, elsewhere, stranger, done, row("f6"))
        val thread = mail(mine, "Hello", mine = false)
        assertEquals(setOf("a1", "f6"), CommitmentReconciler.candidates(rows, thread).map { it.id }.toSet())
        assertEquals(4, CommitmentReconciler.candidates(rows, chat("Hello")).size)
        assertTrue(CommitmentReconciler.candidates(rows, thread.copy(texts = emptyList())).isEmpty())
        assertTrue("\"mustAct\":\"owner\"" in CommitmentReconciler.prompt(listOf(mine), thread))
    }

    /** CM-05 of Dot's audit: only what the waiting side itself states closes a commitment. */
    @Test fun aQuestionOrSomebodyElsesWordsOnlyAsk() {
        fun status(body: String, quote: String): PromiseStatus {
            val row = CommitmentFixtures.row("a1")
            val answer = JSONObject().put("changes", JSONArray().put(JSONObject().put("id", "a1")
                .put("sourceId", "message_later").put("quote", quote).put("change", "FULFILLED")
                .put("certainty", "clear"))).toString()
            return CommitmentReconciler.apply(listOf(row), CommitmentFixtures.mail(row, body, false), answer, true,
                CommitmentFixtures.NOW).single().status
        }
        assertEquals(PromiseStatus.DONE, status("Hello. I received the list. Shall we talk?", "I received the list."))
        assertEquals(PromiseStatus.DONE, status("I received the list\nHow are you?", "I received the list"))
        assertEquals("a question cut short", PromiseStatus.OPEN,
            status("You say I received the list, is that so?", "I received the list"))
        assertEquals(PromiseStatus.OPEN, status("هل وصلتني القائمة؟", "هل وصلتني القائمة"))
        assertEquals("another one's words", PromiseStatus.OPEN,
            status("Karim wrote: \"I received the list.\" I did not.", "I received the list."))
    }
}
