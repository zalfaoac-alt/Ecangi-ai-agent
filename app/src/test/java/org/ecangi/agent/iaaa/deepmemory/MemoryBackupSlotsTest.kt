package org.ecangi.agent.iaaa.deepmemory

import java.io.IOException
import javax.crypto.spec.SecretKeySpec
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MemoryBackupSlotsTest {
    private val key = SecretKeySpec(ByteArray(32) { 17 }, "AES")
    private val salt = ByteArray(16) { 19 }

    private fun json(time: Long): String = JSONObject().put("format", "eagle-memory").put("version", 1)
        .put("exported", time).put("facts", JSONArray()).put("summaries", JSONObject()).put("sessions", JSONArray()).toString()

    @Test fun partialAndInterruptedWritesNeverTouchTheLatestGoodBackup() {
        val files = mutableMapOf<String, ByteArray>()
        val (a, b) = MemoryBackupSlots.names(salt)
        assertTrue(MemoryBackupSlots.save(key, salt, json(1), files::get) { n, bytes -> files[n] = bytes })
        val old = files.getValue(a).clone()
        assertThrows(IOException::class.java) {
            MemoryBackupSlots.save(key, salt, json(2), files::get) { n, bytes ->
                assertEquals(b, n)
                files[n] = bytes.copyOf(10)
                throw IOException("simulated interrupted provider write")
            }
        }
        assertArrayEquals(old, files.getValue(a))
        assertFalse(MemoryBackupSlots.save(key, salt, json(2), files::get) { n, bytes -> files[n] = bytes.copyOf(10) })
        assertArrayEquals(old, files.getValue(a))
        assertTrue(MemoryBackupSlots.save(key, salt, json(2), files::get) { n, bytes -> files[n] = bytes })
        assertArrayEquals(old, files.getValue(a))
        assertEquals(json(2), String(MemoryCrypto.openBackupWithKey(key, files.getValue(b)), Charsets.UTF_8))
        assertTrue(MemoryBackupSlots.save(key, salt, json(3), files::get) { n, bytes -> assertEquals(a, n); files[n] = bytes })
        assertEquals(json(2), String(MemoryCrypto.openBackupWithKey(key, files.getValue(b)), Charsets.UTF_8))
    }

    @Test fun providerReadFailureNeverTriggersOverwriteAndRotatedSaltKeepsTheOldPair() {
        val files = mutableMapOf<String, ByteArray>()
        assertTrue(MemoryBackupSlots.save(key, salt, json(1), files::get) { n, bytes -> files[n] = bytes })
        val (oldName, _) = MemoryBackupSlots.names(salt)
        var wrote = false
        assertThrows(IOException::class.java) {
            MemoryBackupSlots.save(key, salt, json(2), { throw IOException("provider not readable") }) { _, _ -> wrote = true }
        }
        assertFalse(wrote)
        val old = files.getValue(oldName).clone()
        assertTrue(MemoryBackupSlots.save(key, ByteArray(16) { 9 }, json(2), files::get) { n, bytes -> files[n] = bytes })
        assertArrayEquals(old, files.getValue(oldName))
    }

    @Test fun invalidSnapshotIsRefusedBeforeProviderAccessAndTamperedReadbackDoesNotPass() {
        var touched = false
        assertThrows(IllegalArgumentException::class.java) {
            MemoryBackupSlots.save(key, salt, """{"format":"eagle-memory","version":1,"exported":1}""",
                { touched = true; null }) { _, _ -> touched = true }
        }
        assertFalse(touched)
        val files = mutableMapOf<String, ByteArray>()
        assertFalse(MemoryBackupSlots.save(key, salt, json(1), files::get) { n, bytes ->
            files[n] = bytes.clone().apply { this[lastIndex] = (last().toInt() xor 1).toByte() }
        })
    }
    @Test fun versionTwoDoesNotReplaceThePriorGoodSlotOnBadExplicitNotes() {
        val files = mutableMapOf<String, ByteArray>()
        val (a, b) = MemoryBackupSlots.names(salt)
        assertTrue(MemoryBackupSlots.save(key, salt, json(1), files::get) { n, bytes -> files[n] = bytes })
        val original = files.getValue(a).clone()
        val v2 = JSONObject(json(2)).put("version", 2)
        assertThrows(IllegalArgumentException::class.java) {
            MemoryBackupSlots.save(key, salt, v2.toString(), { error("must reject before provider access") }) { _, _ -> }
        }
        v2.put(ExplicitMemoryBackup.FIELD, JSONObject().put("active", JSONArray()).put("trash", JSONArray()))
        assertTrue(MemoryBackupSlots.save(key, salt, v2.toString(), files::get) { n, bytes -> files[n] = bytes })
        assertArrayEquals(original, files.getValue(a))
        val checked = MemoryRestoreInput.parse(String(MemoryCrypto.openBackupWithKey(key, files.getValue(b)), Charsets.UTF_8))
        assertNotNull(checked.explicit)
    }
}
