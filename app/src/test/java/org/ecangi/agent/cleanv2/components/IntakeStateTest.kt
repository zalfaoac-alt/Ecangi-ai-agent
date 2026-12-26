package org.ecangi.agent.cleanv2.components

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.deepmemory.FakePhone
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class IntakeStateTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun nothingChosenLeavesNoLineAndNoMessage() = runBlocking {
        val state = IntakeState()
        assertEquals(emptyList<String>() to "", state.receive(FakePhone(folder.root), emptyList()))
        assertEquals("", state.line)
    }
}
