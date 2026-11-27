package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ExportLauncherTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun onlyAgentOutputsCanBeExported() {
        val outputs = File(tmp.root, "agent_outputs").apply { mkdirs() }
        val ok = File(outputs, "cv.txt").apply { writeText("x") }
        val other = File(tmp.root, "keys.txt").apply { writeText("x") }
        assertTrue(canExport(ok, tmp.root))
        assertFalse(canExport(other, tmp.root))
        assertFalse(canExport(null, tmp.root))
    }
}
