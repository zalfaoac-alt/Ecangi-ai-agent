package org.ecangi.agent.iaaa.deepmemory

import java.io.File
import javax.crypto.KeyGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ArchiveFilesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test fun theSchemaCreatesTheFourArchiveTables() {
        val all = ArchiveFiles.SCHEMA.joinToString(" ")
        listOf("items", "fts", "vocab", "marks").forEach { assertTrue(it, all.contains(" $it")) }
        assertTrue(ArchiveFiles.SCHEMA.all { it.contains("IF NOT EXISTS") })
    }

    @Test fun theVocabularyQueryHasOneMarkPerWord() {
        assertEquals("SELECT term, doc FROM vocab WHERE term IN (?,?,?)", ArchiveFiles.vocabQuery(3))
    }

    @Test fun thePassphraseIsCreatedSealedAndReadBackTheSame() {
        val file = File(tmp.root, "archive-key.enc")
        val first = ArchiveFiles.passphrase(file, key)
        assertEquals(64, first.length)
        assertFalse(file.readText(Charsets.ISO_8859_1).contains(first))
        assertEquals(first, ArchiveFiles.passphrase(file, key))
    }

    @Test fun anUnreadableKeyFileIsSetAsideAndReplaced() {
        val file = File(tmp.root, "archive-key.enc").apply { writeBytes(ByteArray(40) { 7 }) }
        val fresh = ArchiveFiles.passphrase(file, key)
        assertEquals(64, fresh.length)
        assertEquals(1, tmp.root.listFiles()!!.count { it.name.contains(".unreadable-") })
        assertEquals(fresh, ArchiveFiles.passphrase(file, key))
    }

    @Test fun failedPreservationOfAnUnreadableArchiveKeyMustNotReplaceIt() {
        val bytes = ByteArray(40) { 7 }
        val file = File(tmp.root, "archive-key.enc").apply { writeBytes(bytes) }
        val result = runCatching { ArchiveFiles.passphrase(file, key) { _, _ -> false } }
        assertTrue("a failed preservation is not success", result.isFailure)
        assertTrue("the unreadable original stays intact", bytes.contentEquals(file.readBytes()))
    }

    @Test fun authoritativePassphraseIsPreservedWhenDeviceKeyIsWrong() {
        val file = File(tmp.root, "facts-key.enc")
        val original = ArchiveFiles.authoritativePassphrase(file, key, false)
        val before = file.readBytes()
        val wrong = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        assertTrue(runCatching { ArchiveFiles.authoritativePassphrase(file, wrong,
            true) }.exceptionOrNull() is SecureJson.Damaged)
        assertTrue(before.contentEquals(file.readBytes()))
        assertEquals(original, ArchiveFiles.authoritativePassphrase(file, key, true))
        assertEquals(listOf("facts-key.enc"), tmp.root.listFiles()!!.map { it.name })
    }

    @Test fun missingAuthoritativePassphraseIsNeverRegenerated() {
        val file = File(tmp.root, "facts-key.enc")
        assertTrue(runCatching { ArchiveFiles.authoritativePassphrase(file, key,
            true) }.exceptionOrNull() is SecureJson.Damaged)
        assertFalse(file.exists())
        assertTrue(tmp.root.listFiles()!!.isEmpty())
    }

    @Test fun invalidAuthoritativePassphraseIsNeverRotatedEvenWithoutDatabase() {
        val file = File(tmp.root, "facts-key.enc").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        assertTrue(runCatching { ArchiveFiles.authoritativePassphrase(file, key,
            false) }.exceptionOrNull() is SecureJson.Damaged)
        assertTrue(file.readBytes().contentEquals(byteArrayOf(1, 2, 3)))
    }

    @Test fun twoFreshPassphrasesDiffer() {
        val a = ArchiveFiles.passphrase(File(tmp.root, "a.enc"), key)
        val b = ArchiveFiles.passphrase(File(tmp.root, "b.enc"), key)
        assertNotEquals(a, b)
    }

    @Test fun setAsideMovesTheDatabaseAndItsSideFiles() {
        val db = File(tmp.root, "eagle_archive.db").apply { writeText("x") }
        File(tmp.root, "eagle_archive.db-wal").writeText("y")
        ArchiveFiles.setAside(db)
        assertFalse(db.exists())
        val moved = tmp.root.listFiles()!!.map { it.name }
        assertEquals(2, moved.count { it.contains(".unreadable-") })
        assertTrue(moved.none { it == "eagle_archive.db-wal" })
    }

    @Test fun aPartialArchivePreservationMustFailAndLeaveTheOriginalDatabaseAndSideFileRecoverable() {
        val db = File(tmp.root, "archive.db").apply { writeText("synthetic main") }
        val wal = File(tmp.root, "archive.db-wal").apply { writeText("synthetic side") }
        val attempt = runCatching { ArchiveFiles.setAside(db) { from, to ->
            if (from == wal) false else from.renameTo(to)
        } }
        assertTrue("do not start a new archive after only part was preserved", attempt.isFailure)
        assertEquals("synthetic main", db.readText())
        assertEquals("synthetic side", wal.readText())
    }

    @Test fun setAsideDoesNothingWhenThereIsNoFile() {
        ArchiveFiles.setAside(File(tmp.root, "none.db"))
        assertTrue(tmp.root.listFiles()!!.isEmpty())
    }
}
