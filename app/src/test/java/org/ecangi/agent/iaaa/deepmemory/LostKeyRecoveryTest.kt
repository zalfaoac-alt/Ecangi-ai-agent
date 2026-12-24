package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LostKeyRecoveryTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun everythingTheLostKeySealedIsKeptTogetherAndTheRestIsUntouched() {
        val files = tmp.newFolder("files")
        val noBackup = tmp.newFolder("no-backup")
        val databases = tmp.newFolder("databases")
        val sealed = MemoryCrypto.seal(KeyWrap.newKey(), "[]".toByteArray())
        fun File.with(name: String, bytes: ByteArray) =
            File(this, name).also { it.parentFile?.mkdirs(); it.writeBytes(bytes) }
        val moved = mapOf(
            files.with("deepmemory/facts.json", sealed) to "files/deepmemory/facts.json",
            files.with("chat_sessions.json.prev", sealed) to "files/chat_sessions.json.prev",
            files.with("projects.json.migrated-5", "old".toByteArray()) to "files/projects.json.migrated-5",
            files.with(VaultState.FILE, "{}".toByteArray()) to "files/${VaultState.FILE}",
            noBackup.with("eagle_facts.db", byteArrayOf(1)) to "no-backup/eagle_facts.db",
            noBackup.with("eagle_facts.db-wal", byteArrayOf(2)) to "no-backup/eagle_facts.db-wal",
            noBackup.with("facts-key.enc", sealed) to "no-backup/facts-key.enc",
            databases.with("eagle_vault.db", byteArrayOf(3)) to "databases/eagle_vault.db")
        val stays = listOf(files.with("memory-backups/copy.eagle", byteArrayOf(4)),
            files.with("plain.txt", byteArrayOf(5)),
            files.with("lost-key-3/files/older", sealed), noBackup.with("androidx.work.workdb", byteArrayOf(6)),
            databases.with("other.db", byteArrayOf(7)))
        val before = moved.keys.associateWith { it.readBytes() }
        assertEquals(moved.size, LostKeyRecovery.setAside(files, noBackup, databases, 9))
        moved.forEach { (from, to) ->
            assertFalse(from.path, from.exists())
            assertArrayEquals(to, before[from], File(files, "lost-key-9/$to").readBytes())
        }
        stays.forEach { assertTrue(it.path, it.isFile) }
    }
}
