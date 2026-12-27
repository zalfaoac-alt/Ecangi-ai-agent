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
}
