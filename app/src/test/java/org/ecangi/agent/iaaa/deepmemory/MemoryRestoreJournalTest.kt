package org.ecangi.agent.iaaa.deepmemory

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import javax.crypto.spec.SecretKeySpec

class MemoryRestoreJournalTest {
    @get:Rule val tmp = TemporaryFolder()
    private val names = listOf("deepmemory/facts.json", "deepmemory/summaries.json", "chat_sessions.json", "projects.json")
    private val key = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")

    @Before fun setKey() {
        DeviceKey.resetForTests()
        DeviceKey.init(tmp.newFolder("key-root"))
        DeviceKey.override = { key }
    }

    @After fun resetKey() {
        DeviceKey.override = null
        DeviceKey.resetForTests()
    }

    private fun before(root: File) {
        names.forEach { name ->
            val target = File(root, name)
            target.parentFile?.mkdirs()
            target.writeBytes(SecureJson.encode("old:$name"))
        }
    }

    private fun after() = names.associateWith { SecureJson.encode("new:$it") }
    private fun read(root: File, name: String) = SecureJson.decode(File(root, name).readBytes())

    @Test fun noLiveMutationBeforeSavedIntent() {
        val root = tmp.newFolder()
        before(root)
        val tx = MemoryRestoreJournal.CheckedTransaction { boundary, _ ->
            if (boundary == MemoryRestoreJournal.Boundary.BEFORE_INTENT) throw IOException("cut before intent")
        }
        assertThrows(IOException::class.java) { tx.commit(root, after()) }
        assertFalse(MemoryRestoreJournal.recover(root))
        names.forEach { assertEquals("old:$it", read(root, it)) }
    }

    @Test fun interruptionAtEveryInstallRecoversAllExactlyOnce() {
        for (cut in listOf<String?>(null) + names) {
            val root = tmp.newFolder()
            before(root)
            val staged = after()
            val tx = MemoryRestoreJournal.CheckedTransaction { boundary, file ->
                if ((cut == null && boundary == MemoryRestoreJournal.Boundary.INTENT_DURABLE) ||
                    (cut != null && boundary == MemoryRestoreJournal.Boundary.AFTER_INSTALL && file == cut)
                ) throw IOException("interrupted at checkpoint")
            }
            assertThrows(IOException::class.java) { tx.commit(root, staged) }
            assertThrows(MemoryRestoreJournal.PendingRecovery::class.java) { MemoryRestoreJournal.requireNoPending(root) }
            val index = names.indexOf(cut)
            names.forEachIndexed { i, name -> assertEquals(if (i <= index) "new:$name" else "old:$name", read(root, name)) }
            var invalidated = 0
            assertTrue(MemoryRestoreJournal.recover(root) { invalidated++ })
            staged.forEach { (name, content) -> assertArrayEquals(content, File(root, name).readBytes()) }
            MemoryRestoreJournal.requireNoPending(root)
            assertFalse(MemoryRestoreJournal.recover(root) { invalidated++ })
            assertEquals(1, invalidated)
        }
    }

    @Test fun automaticRollbackCompanionsAreRetiredBeforeTheMarkerClears() {
        val root = tmp.newFolder()
        before(root)
        val chat = File(root, "chat_sessions.json")
        val stale = listOf(File(chat.path + ".bak"), File(chat.path + ".new"), File(chat.path + ".prev"),
            File(root, "deepmemory/facts.json.prev"), File(root, "deepmemory/summaries.json.tmp"), File(root, "projects.json.prev"))
        stale.forEach { it.writeBytes(SecureJson.encode("older")) }
        val independent = File(root, "projects.json.damaged-archive").also { it.writeText("preserve") }
        MemoryRestoreJournal.commit(root, after()) {
            assertThrows(MemoryRestoreJournal.PendingRecovery::class.java) { MemoryRestoreJournal.requireNoPending(root) }
            assertTrue(stale.none { it.exists() })
        }
        assertEquals("preserve", independent.readText())
        assertFalse(MemoryRestoreJournal.recover(root))
        names.forEach { assertEquals("new:$it", read(root, it)) }
    }

    @Test fun invalidationFailureKeepsIntentAndNextRecoveryIsIdempotent() {
        val root = tmp.newFolder()
        before(root)
        val staged = after()
        assertThrows(IOException::class.java) { MemoryRestoreJournal.commit(root, staged) { throw IOException("invalidation failed") } }
        assertThrows(MemoryRestoreJournal.PendingRecovery::class.java) { MemoryRestoreJournal.requireNoPending(root) }
        assertTrue(MemoryRestoreJournal.recover(root))
        staged.forEach { (name, content) -> assertArrayEquals(content, File(root, name).readBytes()) }
        assertFalse(MemoryRestoreJournal.recover(root))
    }

    @Test fun unauthorizedAndUnsealedInputsCannotPublishIntent() {
        val root = tmp.newFolder()
        before(root)
        for (id in listOf("../outside.json", "execution_tasks.json", "deepmemory/other.json")) {
            assertThrows(IllegalArgumentException::class.java) {
                MemoryRestoreJournal.commit(root, mapOf(id to SecureJson.encode("unrelated")))
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            MemoryRestoreJournal.commit(root, mapOf(names.first() to "unsealed".toByteArray()))
        }
        assertFalse(MemoryRestoreJournal.recover(root))
        names.forEach { assertEquals("old:$it", read(root, it)) }
    }

    @Test fun unavailableKeyKeepsJournalAndPreservesStoresUntilRecovery() {
        val root = tmp.newFolder()
        before(root)
        val tx = MemoryRestoreJournal.CheckedTransaction { boundary, _ ->
            if (boundary == MemoryRestoreJournal.Boundary.INTENT_DURABLE) throw IOException("cut after intent")
        }
        assertThrows(IOException::class.java) { tx.commit(root, after()) }
        val intent = root.listFiles()!!.single { it.name.startsWith(".eagle-memory-restore") }
        assertTrue(MemoryCrypto.isSealed(intent.readBytes()))
        val original = intent.readBytes()
        DeviceKey.override = { null }
        assertThrows(SecureJson.Damaged::class.java) { MemoryRestoreJournal.recover(root) }
        assertArrayEquals(original, intent.readBytes())
        assertThrows(MemoryRestoreJournal.PendingRecovery::class.java) { MemoryRestoreJournal.requireNoPending(root) }
        DeviceKey.override = { key }
        names.forEach { assertEquals("old:$it", read(root, it)) }
        assertTrue(MemoryRestoreJournal.recover(root))
    }

    @Test fun damagedJournalNeverFallsBackToAnOlderIntent() {
        val root = tmp.newFolder()
        before(root)
        val tx = MemoryRestoreJournal.CheckedTransaction { boundary, _ ->
            if (boundary == MemoryRestoreJournal.Boundary.INTENT_DURABLE) throw IOException("cut after intent")
        }
        assertThrows(IOException::class.java) { tx.commit(root, after()) }
        val intent = root.listFiles()!!.single { it.name.startsWith(".eagle-memory-restore") }
        File(intent.path + ".prev").writeBytes(intent.readBytes())
        intent.writeText("damaged")
        assertThrows(IllegalStateException::class.java) { MemoryRestoreJournal.recover(root) }
        assertTrue(intent.exists())
        assertEquals("damaged", intent.readText())
        names.forEach { assertEquals("old:$it", read(root, it)) }
    }
}
