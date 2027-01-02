package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MemoryRestoreDestinationTest {
    @get:Rule val root = TemporaryFolder()

    private fun store(path: String, body: String) = File(root.root, path).also {
        it.parentFile?.mkdirs()
        it.writeText(body)
    }

    @Test fun cleanDestinationAndReadableLegacyFactsCanBeVerified() {
        MemoryRestoreDestination.verify(root.root)
        val facts = store("deepmemory/facts.json", """{"version":2,"facts":[]}""")
        store("deepmemory/summaries.json", "{}")
        store("chat_sessions.json", "[]")
        store("projects.json", "[]")
        MemoryRestoreDestination.verify(root.root)
        assertEquals("""{"version":2,"facts":[]}""", facts.readText())
    }

    @Test fun corruptLastStoreDoesNotRotateAnyFilesEvenWithAReadablePreviousCopy() {
        val facts = store("deepmemory/facts.json", "[]")
        val bad = store("projects.json", """[{"name":"missing id"}]""")
        val previous = store("projects.json.prev", "[]")
        val before = bad.readText()
        assertThrows(SecureJson.Damaged::class.java) { MemoryRestoreDestination.verify(root.root) }
        assertEquals(before, bad.readText())
        assertEquals("[]", previous.readText())
        assertEquals("[]", facts.readText())
        assertFalse(File(root.root, "memory-restore-progress").exists())
    }

    @Test fun missingPrimaryAndUnresolvedAtomicFileRecoveryAreNotTreatedAsEmpty() {
        val prior = store("deepmemory/facts.json.prev", "[]")
        assertThrows(SecureJson.Damaged::class.java) { MemoryRestoreDestination.verify(root.root) }
        assertEquals("[]", prior.readText())
        assertTrue(prior.delete())
        val history = store("chat_sessions.json", "[]")
        val recovery = store("chat_sessions.json.bak", "[]")
        assertThrows(SecureJson.Damaged::class.java) { MemoryRestoreDestination.verify(root.root) }
        assertEquals("[]", history.readText())
        assertEquals("[]", recovery.readText())
    }

    @Test fun aSealedPrimaryThatCannotBeOpenedIsKeptIntact() {
        val saved = DeviceKey.override
        try {
            DeviceKey.override = { javax.crypto.spec.SecretKeySpec(ByteArray(32) { 4 }, "AES") }
            val file = File(root.root, "projects.json")
            val bytes = SecureJson.encode("[]")
            file.writeBytes(bytes)
            DeviceKey.override = { null }
            assertThrows(SecureJson.Damaged::class.java) { MemoryRestoreDestination.verify(root.root) }
            assertArrayEquals(bytes, file.readBytes())
            assertEquals(listOf("projects.json"), root.root.list()!!.toList())
        } finally {
            DeviceKey.override = saved
        }
    }
}
