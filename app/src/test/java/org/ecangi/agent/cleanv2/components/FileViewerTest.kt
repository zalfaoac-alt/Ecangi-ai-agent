package org.ecangi.agent.cleanv2.components

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.openForViewing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FileViewerTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun aTextFileOpensAndABrokenOneSaysSo() = runBlocking {
        val good = File(folder.root, "a.txt").apply { writeText("مرحبا\nبالعالم") }
        val opened = openForViewing(good)
        assertFalse(opened.failed)
        assertEquals("مرحبا\nبالعالم", opened.pages?.text(0))
        assertEquals(false, opened.pages?.drawn)
        val bad = File(folder.root, "b.docx").apply { writeText("not a zip") }
        assertTrue(openForViewing(bad).failed)
    }
}
