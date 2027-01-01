package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.DAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.NOW
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitmentChatsTest {
    private fun session(id: String, vararg messages: ChatMessage, trashed: Boolean = false) =
        ChatSession(id, "Title $id", messages.toList(), NOW, trashed = trashed)

    @Test fun onlyHisOwnNewWordsAreRead() {
        val sessions = listOf(
            session("one", ChatMessage("user", "I promised Dana.", NOW - 5),
                ChatMessage("assistant", "Noted.", NOW - 4)),
            session("two", ChatMessage("user", "Old", NOW - 90 * DAY), ChatMessage("user", " ", NOW - 3)),
            session("bin", ChatMessage("user", "Thrown away", NOW - 5), trashed = true))
        val read = CommitmentChats.read(sessions, CommitmentState(), NOW)
        assertEquals("I promised Dana.", read.threads.single().texts.single().body)
        assertEquals(true, read.threads.single().texts.single().mine)
        assertEquals("Title one", read.threads.single().label)
        assertEquals(NOW, read.state.chatsTo)
        assertTrue(CommitmentChats.read(sessions, read.state, NOW + 1).threads.isEmpty())
    }

    @Test fun aLongBacklogIsReadInOrderOverSeveralRounds() {
        val many = session("one", *(1..100).map { ChatMessage("user", "Note $it", NOW - 1000 + it) }.toTypedArray())
        val first = CommitmentChats.read(listOf(many), CommitmentState(), NOW)
        assertEquals(60, first.threads.single().texts.size)
        assertEquals(SourceOutcome.PARTIAL, first.report.outcome)
        val second = CommitmentChats.read(listOf(many), first.state, NOW)
        assertEquals("Note 61", second.threads.single().texts.first().body)
        assertEquals(SourceOutcome.OK, second.report.outcome)
    }

    @Test fun manySmallConversationsAreFinishedInTurns() {
        val sessions = (1..20).map { session("s$it", ChatMessage("user", "Note $it", NOW - 100 + it)) }
        var state = CommitmentState()
        val read = mutableListOf<String>()
        repeat(4) {
            val round = CommitmentChats.read(sessions, state, NOW)
            assertTrue(round.threads.size <= 6)
            read += round.threads.map { it.id }
            state = round.state
        }
        assertEquals(sessions.map { it.id }, read)
    }

    /** CM-04 of Dot's audit: nothing he wrote is passed over, however long, and nothing is read twice. */
    @Test fun longNotesAndNotesOfOneMomentAreReadWholeAndOnce() {
        val long = (1..12_000).joinToString(" ")
        val at = NOW - 50
        val many = (1..80).map { ChatMessage("user", "Note $it", at) }.toTypedArray()
        val sessions = listOf(session("one", ChatMessage("user", long, at - 1), *many),
            session("two", ChatMessage("user", "Same moment", at)))
        var state = CommitmentState()
        val texts = mutableListOf<Pair<String, SourceText>>()
        var rounds = 0
        do {
            val read = CommitmentChats.read(sessions, state, NOW)
            texts += read.threads.flatMap { thread -> thread.texts.map { thread.id to it } }
            state = CommitmentState.decode(CommitmentState.encode(read.state))
        } while (read.report.outcome == SourceOutcome.PARTIAL && ++rounds < 20)
        assertEquals(CommitmentFiles.passages(long), texts.map { it.second.body }.filter { it.length > 20 })
        assertEquals((1..80).map { "Note $it" }.toSet(),
            texts.map { it.second.body }.filter { it.startsWith("Note") }.toSet())
        assertTrue(texts.any { it.second.body == "Same moment" })
        assertEquals("each passage once, each with its own name", texts.size,
            texts.map { it.first to it.second.id }.toSet().size)
        assertEquals(NOW, state.chatsTo)
        assertTrue("nothing is left to remember", state.chatsRead.isEmpty())
    }
}
