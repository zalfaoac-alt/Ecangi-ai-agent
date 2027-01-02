package org.ecangi.agent.iaaa.deepmemory

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.SovereignMemory
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ExplicitMemoryBackupTest {
    @get:Rule val dir = TemporaryFolder()
    private fun memory(name: String) = SovereignMemory(MemoryStore(File(dir.root, name)),
        MemoryStore(File(dir.root, "$name-trash")))
    private fun legacySecret(name: String, e: SovereignMemory.Entry) { val s = MemoryStore(File(dir.root, name));
        s.save(s.load() + e) }
    private fun root(snapshot: SovereignMemory.Snapshot) =
        JSONObject().put("format", "eagle-memory").put("version", 2).put(ExplicitMemoryBackup.FIELD,
        ExplicitMemoryBackup.encode(snapshot))

    @Test fun encryptedExplicitNotesRoundTripWithoutTaskReplayOrSecrets() = runBlocking {
        val source = memory("source")
        val normal = source.remember("مفضّل", "الموجة هادئة")
        val discarded = source.remember("old", "fixture note")
        assertTrue(source.forget(discarded.id))
        // C4: memory refuses a secret; this one stands for a note written before that rule (legacy data).
        assertTrue(runCatching { source.remember("password",
            "synthetic-credential-value") }.exceptionOrNull() is SovereignMemory.SecretRefused)
        legacySecret("source", SovereignMemory.Entry("legacy-secret", "password", "synthetic-credential-value", 3))
        val json = root(source.snapshotForBackup()).toString()
        assertFalse(json.contains("synthetic-credential-value"))
        assertFalse(root(source.snapshotForBackup()).has("tasks"))
        val pass = "fixture-passphrase".toCharArray()
        val salt = ByteArray(16) { 31 }
        val encrypted = MemoryBackup.seal(MemoryCrypto.passphraseKey(pass, salt), salt, json)
        val parsed = MemoryRestoreInput.parse(MemoryBackup.openBytes(encrypted, pass))
        assertFalse(parsed.empty)
        val target = memory("target")
        target.mergeBackup(requireNotNull(parsed.explicit))
        target.mergeBackup(requireNotNull(parsed.explicit))
        val reopened = memory("target")
        assertEquals(normal, reopened.recall("مفضّل").single())
        assertEquals("•••", reopened.recall("password").single().value)
        assertEquals(listOf(discarded), reopened.trashed())
        assertTrue(reopened.recall("old").isEmpty())
    }


    @Test fun generatedUuidWithAccountLikeDigitsSurvivesRoundTripUnchanged() {
        val id = "12345678-1234-4234-8234-123456789012"
        assertNotEquals(id, BackupSecretValues.text(id)) // deterministic coverage of the earlier false positive
        val active = SovereignMemory.Entry(id, "label", "ordinary note", 1L)
        val snapshot = SovereignMemory.Snapshot(listOf(active), emptyList())
        assertEquals(snapshot, ExplicitMemoryBackup.decode(ExplicitMemoryBackup.encode(snapshot)))
    }

    @Test fun nonUuidSecretLikeIdentifiersAreStillRefused() {
        for (id in listOf("1234567812341234", "12345678-1234-1234-8234-123456789012", "legacy id with spaces")) {
            val row = SovereignMemory.Entry(id, "label", "ordinary note", 1L)
            val snapshot = SovereignMemory.Snapshot(listOf(row), emptyList())
            assertThrows(IllegalArgumentException::class.java) { ExplicitMemoryBackup.encode(snapshot) }
            val malformed = JSONObject().put("active", org.json.JSONArray().put(
                JSONObject().put("id", id).put("key", row.key).put("value", row.value).put("timestamp", row.timestamp)
            )).put("trash", org.json.JSONArray())
            assertThrows(IllegalArgumentException::class.java) { ExplicitMemoryBackup.decode(malformed) }
        }
    }

    @Test fun olderPortableCopyCannotReviveLocalTrashOrReplaceCurrentNotes() = runBlocking {
        val local = memory("local")
        val deleted = local.remember("older", "fixture")
        val current = local.remember("current", "kept")
        assertTrue(local.forget(deleted.id))
        local.mergeBackup(SovereignMemory.Snapshot(listOf(deleted), listOf(current)))
        assertEquals(listOf(current), local.recallAll())
        assertEquals(listOf(deleted), local.trashed())
    }

    @Test fun versionTwoCannotSilentlyOmitOrAcceptConflictingRows() {
        val source = SovereignMemory.Entry("id", "label", "text", 1)
        assertThrows(IllegalArgumentException::class.java) {
            MemoryRestoreInput.parse("""{"format":"eagle-memory","version":2,"facts":[]}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            MemoryRestoreInput.parse(root(SovereignMemory.Snapshot(listOf(source), listOf(source))).toString())
        }
        assertNull(MemoryRestoreInput.parse("""{"format":"eagle-memory","version":1,"facts":[]}""").explicit)
    }

    @Test fun fifthStageResumesOnlyInTheMatchingJournalVersion() = runBlocking {
        val f = File(dir.root, "checkpoint")
        val bytes = byteArrayOf(1, 2, 9)
        val seen = mutableListOf<Int>()
        val first = (0..4).map { n -> suspend { if (n == 4) error("interrupted"); seen.add(n); Unit } }
        assertTrue(runCatching { MemoryRestoreJournal(f, 5).applySuspending(bytes, first) }.isFailure)
        assertEquals(listOf(0, 1, 2, 3), seen)
        assertThrows(SecureJson.Damaged::class.java) { MemoryRestoreJournal(f).nextStage(bytes) }
        val follow = (0..4).map { n -> suspend { seen.add(n); Unit } }
        assertTrue(MemoryRestoreJournal(f, 5).applySuspending(bytes, follow))
        assertEquals(listOf(0, 1, 2, 3, 4), seen)
        assertFalse(f.exists())
    }
    @Test fun unreadableSourceNotesCannotBeExportedAsAnEmptySnapshot() = runBlocking {
        val source = memory("source")
        source.remember("test", "fixture")
        val broken = File(dir.root, "source")
        broken.writeText("not a valid record")
        assertTrue(runCatching { source.snapshotForBackup() }.exceptionOrNull() is SecureJson.Damaged)
        assertEquals("not a valid record", broken.readText())
    }
}
