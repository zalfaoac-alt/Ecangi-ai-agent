package org.ecangi.agent

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class AfterStartTest {
    @Test fun `the folders looked at are the three where his files appear`() {
        assertEquals(listOf("documents", "documents/created", "agent_outputs"),
            AfterStart.folders(File("/data")).map { it.relativeTo(File("/data")).invariantSeparatorsPath })
    }
}
