package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.NOW
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.chat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CommitmentTurnsTest {
    @get:Rule val folder = TemporaryFolder()

    private val mixed = chat("poison").let {
        it.copy(id = "mixed", texts = it.texts + SourceText("chat-000009", NOW, true, "good"))
    }
    private val other = chat("fine").copy(id = "other")

    @Test fun onlyTheOneImpossibleMessageIsGivenUp() = runBlocking {
        val phone = FakeCommitmentPorts(folder.root)
        val understood = mutableListOf<String>()
        val turns = CommitmentTurns(phone.work()) { thread ->
            require(thread.texts.none { it.body == "poison" }) { "senseless answer" }
            understood += thread.texts.map { it.body }
        }
        assertEquals(setOf("mixed"), turns.all(listOf(mixed, other)))
        assertEquals(setOf("mixed"), turns.all(listOf(mixed, other)))
        assertEquals(emptySet<String>(), turns.all(listOf(mixed, other)))
        assertEquals("each good message is understood exactly once", listOf("fine", "good"), understood)
        assertEquals(1, phone.states.load().health.skipped)
        assertTrue("nothing is left behind", phone.states.load().tries.isEmpty())
    }

    @Test fun withoutAnAnswerNothingCountsAsAnError() = runBlocking {
        val phone = FakeCommitmentPorts(folder.root).apply { online = false }
        val work = phone.work()
        val turns = CommitmentTurns(work) { work.ask("question") }
        repeat(5) { assertEquals(setOf("mixed", "other"), turns.all(listOf(mixed, other))) }
        assertTrue(phone.states.load().tries.isEmpty())
        assertEquals(0, phone.states.load().health.skipped)
    }
}
