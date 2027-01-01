package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.documents.DocumentFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant
import java.time.ZoneOffset

class FileOriginTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun whatEagleMadeIsNotWhatHeAttached() {
        val made = File(DocumentFiles.directory(folder.root).apply { mkdirs() }, "a.pdf").apply { writeText("x") }
        val attached = File(File(folder.root, "documents").apply { mkdirs() }, "b.pdf").apply { writeText("x") }
        assertTrue(FileOrigin.madeByEagle(made, folder.root))
        assertFalse(FileOrigin.madeByEagle(attached, folder.root))
        attached.setLastModified(Instant.parse("2026-12-26T13:05:00Z").toEpochMilli())
        val words = FileOrigin.words(attached, folder.root, ZoneOffset.UTC)
        assertTrue(words, "2026" in words && "1:05" in words)
        assertEquals("", FileOrigin.words(File(folder.root, "gone"), folder.root))
    }
}
