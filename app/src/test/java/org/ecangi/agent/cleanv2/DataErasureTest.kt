package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** PRC-15: the deletion itself runs on a phone in PrivacyDeviceTest; here, what counts as his files. */
class DataErasureTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun onlyTheFilesHeAttachedAndThoseEagleMadeAreCounted() {
        listOf("documents/a.pdf", "documents/deep/b.txt", "agent_outputs/c.docx", "deepmemory/facts.json",
            "chat_sessions.json")
            .forEach { File(folder.root, it).apply { parentFile!!.mkdirs(); writeText("x") } }
        assertEquals(setOf("a.pdf", "b.txt", "c.docx"), DataErasure.files(folder.root).map { it.name }.toSet())
    }

    @Test fun everyAreaHasItsOwnName() = speaking("en") {
        assertEquals(4, DataErasure.Area.values().map(DataErasure::name).distinct().size)
    }

    @Test fun countingFilesForErasureNeverFollowsAnAliasIntoMemory() {
        val documents = File(folder.root, "documents").apply { mkdirs() }
        val legitimate = File(documents, "ordinary.txt").apply { writeText("ordinary") }
        val memory = File(folder.root, "deepmemory").apply { mkdirs() }
        val private = File(memory, "synthetic-facts.json").apply { writeText("synthetic fact") }
        java.nio.file.Files.createSymbolicLink(File(documents, "alias").toPath(), memory.toPath())
        assertEquals(listOf(legitimate.canonicalFile), DataErasure.files(folder.root).map { it.canonicalFile })
        assertEquals("synthetic fact", private.readText())
    }
}
