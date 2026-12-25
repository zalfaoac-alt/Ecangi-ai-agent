package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.chat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CommitmentPortsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun aSourceThatCannotBeReadNeverMovesItsProgress() = runBlocking {
        val phone = FakeCommitmentPorts(folder.root).apply { online = false; notes = listOf(chat("Hello")) }
        val before = CommitmentState()
        assertSame(before, phone.mail(before) { true }.state)
        val read = phone.chats(before)
        assertTrue(read.threads.isEmpty())
        assertEquals(0, read.state.chatsTo)
        assertEquals(SourceOutcome.UNAVAILABLE, read.report.outcome)
    }
}
