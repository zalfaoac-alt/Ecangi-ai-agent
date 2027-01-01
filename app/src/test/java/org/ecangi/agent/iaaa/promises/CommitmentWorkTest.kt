package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.row
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CommitmentWorkTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun aRoundAsksOnlySoManyQuestions() = runBlocking {
        val phone = FakeCommitmentPorts(folder.root)
        val work = phone.work()
        val answered = (1..CommitmentWork.MAX_QUESTIONS + 5).count {
            work.attempt { work.ask("hello") } == CommitmentWork.Outcome.DONE }
        assertEquals(CommitmentWork.MAX_QUESTIONS, answered)
        assertEquals(CommitmentWork.MAX_QUESTIONS, phone.questions.size)
    }

    @Test fun afterStopEveryStepIsRefused() {
        val phone = FakeCommitmentPorts(folder.root)
        val work = phone.work()
        phone.alive = false
        assertThrows(CancellationException::class.java) { work.save { it.copy(lastSearch = 1) } }
        assertThrows(CancellationException::class.java) { work.write { it + row("a1") } }
        assertThrows(CancellationException::class.java) { runBlocking { work.attempt { work.ask("hello") } } }
        assertTrue(phone.register.load().isEmpty())
        assertEquals(0, phone.states.load().lastSearch)
    }

    @Test fun aCommitmentCanNeverDisappear() {
        val phone = FakeCommitmentPorts(folder.root)
        phone.register.merge(listOf(row("a1")))
        assertThrows(IllegalStateException::class.java) { phone.work().write { emptyList() } }
        assertEquals(1, phone.register.load().size)
    }

    @Test fun aWrongAnswerIsMissedNotFatal() = runBlocking {
        val work = FakeCommitmentPorts(folder.root).work()
        assertEquals(CommitmentWork.Outcome.SENSELESS, work.attempt { throw IllegalArgumentException("shape") })
        assertEquals(CommitmentWork.Outcome.DONE, work.attempt { })
    }
}
