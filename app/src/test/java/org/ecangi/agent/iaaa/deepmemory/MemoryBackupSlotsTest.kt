package org.ecangi.agent.iaaa.deepmemory

import java.io.IOException
import javax.crypto.spec.SecretKeySpec
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryBackupSlotsTest {
    private val key = SecretKeySpec(ByteArray(32) { 17 }, "AES")
    private val salt = ByteArray(16) { 19 }   // the backup's id, which names its files

    private fun header(id: ByteArray) = BackupEnvelope.Header(id,
        listOf(KeyWrap.wrap(id, Credential.CODE_ONE, KeyWrap.Derived(key, ByteArray(16), 10_000), key)))

    /** Seals, then rotates: the two steps of one backup. */
    private fun save(id: ByteArray, json: String, read: (String) -> ByteArray?,
                     write: (String, ByteArray) -> Unit): Boolean {
        val place = object : MemoryBackupSlots.Place {
            override val keepsDays = false
            override fun names() = emptySet<String>()
            override fun read(name: String) = read(name)
            override fun write(name: String, bytes: ByteArray) = write(name, bytes)
            override fun delete(name: String) = Unit
        }
        return MemoryBackupSlots.save(key, header(id), MemoryBackupSlots.sealed(key, header(id), json), place)
    }

    private fun json(time: Long): String = JSONObject().put("format", "eagle-memory").put("version", 1)
        .put("exported", time).put("facts", JSONArray()).put("summaries", JSONObject()).put("sessions",
            JSONArray()).toString()

    @Test fun partialAndInterruptedWritesNeverTouchTheLatestGoodBackup() {
        val files = mutableMapOf<String, ByteArray>()
        val (a, b) = MemoryBackupSlots.names(salt)
        assertTrue(save(salt, json(1), files::get) { n, bytes -> files[n] = bytes })
        val old = files.getValue(a).clone()
        assertThrows(IOException::class.java) {
            save(salt, json(2), files::get) { n, bytes ->
                assertEquals(b, n)
                files[n] = bytes.copyOf(10)
                throw IOException("simulated interrupted provider write")
            }
        }
        assertArrayEquals(old, files.getValue(a))
        assertFalse(save(salt, json(2), files::get) { n, bytes -> files[n] = bytes.copyOf(10) })
        assertArrayEquals(old, files.getValue(a))
        assertTrue(save(salt, json(2), files::get) { n, bytes -> files[n] = bytes })
        assertArrayEquals(old, files.getValue(a))
        assertEquals(json(2), String(BackupEnvelope.openWithKey(key, files.getValue(b)), Charsets.UTF_8))
        assertTrue(save(salt, json(3), files::get) { n, bytes -> assertEquals(a, n); files[n] = bytes })
        assertEquals(json(2), String(BackupEnvelope.openWithKey(key, files.getValue(b)), Charsets.UTF_8))
    }

    @Test fun providerReadFailureNeverTriggersOverwriteAndRotatedSaltKeepsTheOldPair() {
        val files = mutableMapOf<String, ByteArray>()
        assertTrue(save(salt, json(1), files::get) { n, bytes -> files[n] = bytes })
        val (oldName, _) = MemoryBackupSlots.names(salt)
        var wrote = false
        assertThrows(IOException::class.java) {
            save(salt, json(2), { throw IOException("provider not readable") }) { _, _ -> wrote = true }
        }
        assertFalse(wrote)
        val old = files.getValue(oldName).clone()
        assertTrue(save(ByteArray(16) { 9 }, json(2), files::get) { n, bytes -> files[n] = bytes })
        assertArrayEquals(old, files.getValue(oldName))
    }

    @Test fun invalidSnapshotIsRefusedBeforeProviderAccessAndTamperedReadbackDoesNotPass() {
        var touched = false
        assertThrows(IllegalArgumentException::class.java) {
            save(salt, """{"format":"eagle-memory","version":1,"exported":1}""",
                { touched = true; null }) { _, _ -> touched = true }
        }
        assertFalse(touched)
        val files = mutableMapOf<String, ByteArray>()
        assertFalse(save(salt, json(1), files::get) { n, bytes ->
            files[n] = bytes.clone().apply { this[lastIndex] = (last().toInt() xor 1).toByte() }
        })
    }
    /** Two cloud documents keep their names while a replaced credential changes the key and the id behind them. */
    @Test fun afterAKeyChangeAnInterruptedWriteStillSparesTheLastGoodCopy() {
        val documents = arrayOfNulls<ByteArray>(2)
        var cut = false
        fun place(id: ByteArray) = object : MemoryBackupSlots.Place {
            private fun at(name: String) = MemoryBackupSlots.names(id).indexOf(name)
            override val keepsDays = false
            override fun names() = MemoryBackupSlots.names(id).toSet()
            override fun read(name: String) = documents[at(name)]
            override fun delete(name: String) = Unit
            override fun write(name: String, bytes: ByteArray) {
                documents[at(name)] = if (cut) bytes.copyOf(bytes.size - 9) else bytes
            }
        }
        fun write(id: ByteArray, time: Long, earlier: Map<String, javax.crypto.SecretKey> = emptyMap()) =
            MemoryBackupSlots.save(key, header(id), MemoryBackupSlots.sealed(key, header(id), json(time)), place(id),
                earlier)
        val next = ByteArray(16) { 23 }
        (1L..3L).forEach { assertTrue(write(salt, it)) }
        val good = documents.clone().filterNotNull().maxBy { BackupEnvelope.header(it).sequence }
        val known = mapOf(MemoryBackupSlots.namespace(salt) to key)
        cut = true
        repeat(3) {
            assertFalse(write(next, 4, known))
            assertTrue("attempt $it", documents.any { d -> d.contentEquals(good) })
        }
        cut = false
        assertTrue(write(next, 5, known))
        assertTrue(documents.any { it.contentEquals(good) })
    }

    /** While a credential of his opens only the copies from before, the cloud keeps one of them. */
    @Test fun aHeldCopyStaysInTheCloudUntilItIsReleased() {
        val documents = arrayOfNulls<ByteArray>(2)
        fun place(id: ByteArray, spare: Set<String>) = object : MemoryBackupSlots.Place {
            private fun at(name: String) = MemoryBackupSlots.names(id).indexOf(name)
            override val keepsDays = false
            override val held = spare
            override fun names() = MemoryBackupSlots.names(id).toSet()
            override fun read(name: String) = documents[at(name)]
            override fun delete(name: String) = Unit
            override fun write(name: String, bytes: ByteArray) { documents[at(name)] = bytes }
        }
        val known = mapOf(MemoryBackupSlots.namespace(salt) to key)
        val next = ByteArray(16) { 23 }
        fun write(id: ByteArray, time: Long, held: Set<String> = emptySet()) = assertTrue(MemoryBackupSlots.save(key,
            header(id), MemoryBackupSlots.sealed(key, header(id), json(time)), place(id, held), known))
        fun older() = documents.count { it != null && BackupEnvelope.header(it).id.contentEquals(salt) }
        (1L..3L).forEach { write(salt, it) }
        write(next, 4, known.keys)
        val both = documents.map { checkNotNull(it).clone() }
        assertEquals(1, older())
        repeat(2) { assertTrue("no file is free", runCatching { write(next, 5, known.keys) }.isFailure) }
        assertArrayEquals(both[0], documents[0])
        assertArrayEquals(both[1], documents[1])
        write(next, 8)
        assertEquals(0, older())
    }

    @Test fun versionTwoDoesNotReplaceThePriorGoodSlotOnBadExplicitNotes() {
        val files = mutableMapOf<String, ByteArray>()
        val (a, b) = MemoryBackupSlots.names(salt)
        assertTrue(save(salt, json(1), files::get) { n, bytes -> files[n] = bytes })
        val original = files.getValue(a).clone()
        val v2 = JSONObject(json(2)).put("version", 2)
        assertThrows(IllegalArgumentException::class.java) {
            save(salt, v2.toString(), { error("must reject before provider access") }) { _, _ -> }
        }
        v2.put(ExplicitMemoryBackup.FIELD, JSONObject().put("active", JSONArray()).put("trash", JSONArray()))
        assertTrue(save(salt, v2.toString(), files::get) { n, bytes -> files[n] = bytes })
        assertArrayEquals(original, files.getValue(a))
        val checked = MemoryRestoreInput.parse(
            String(BackupEnvelope.openWithKey(key, files.getValue(b)), Charsets.UTF_8))
        assertNotNull(checked.explicit)
    }
}
