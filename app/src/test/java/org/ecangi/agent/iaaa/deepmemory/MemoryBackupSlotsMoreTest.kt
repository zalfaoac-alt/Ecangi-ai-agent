package org.ecangi.agent.iaaa.deepmemory

import java.io.ByteArrayInputStream
import java.io.InputStream
import javax.crypto.spec.SecretKeySpec
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryBackupSlotsMoreTest {
    private val key = SecretKeySpec(ByteArray(32) { 17 }, "AES")
    private val salt = ByteArray(16) { 19 }

    private fun json(time: Long): String = JSONObject().put("format", "eagle-memory").put("version", 1)
        .put("exported", time).put("facts", JSONArray()).put("summaries", JSONObject()).put("sessions", JSONArray())
        .toString()

    private fun store(files: MutableMap<String, ByteArray>, written: MutableList<String>) =
        { n: String, bytes: ByteArray -> written += n; files[n] = bytes; Unit }

    private fun opened(bytes: ByteArray) = String(BackupEnvelope.openWithKey(key, bytes), Charsets.UTF_8)

    private fun header(id: ByteArray) = BackupEnvelope.Header(id,
        listOf(KeyWrap.wrap(id, Credential.CODE_ONE, KeyWrap.Derived(key, ByteArray(16), 10_000), key)))
    private fun sealed(time: Long, id: ByteArray = salt) = MemoryBackupSlots.sealed(key, header(id), json(time))

    /** The two steps of one backup: sealed and checked first, then written to one of the two files. */
    private fun save(json: String, read: (String) -> ByteArray?, write: (String, ByteArray) -> Unit): Boolean {
        val place = object : MemoryBackupSlots.Place {
            override val keepsDays = false
            override fun names() = emptySet<String>()
            override fun read(name: String) = read(name)
            override fun write(name: String, bytes: ByteArray) = write(name, bytes)
            override fun delete(name: String) = Unit
        }
        return MemoryBackupSlots.save(key, header(salt), MemoryBackupSlots.sealed(key, header(salt), json), place)
    }

    @Test fun slotNamesAreDerivedFromTheSaltAndTheSaltMustHaveSixteenBytes() {
        val (a, b) = MemoryBackupSlots.names(salt)
        assertEquals("Eagle-memory-" + "13".repeat(16) + "-A.eagle", a)
        assertEquals("Eagle-memory-" + "13".repeat(16) + "-B.eagle", b)
        assertThrows(IllegalArgumentException::class.java) { MemoryBackupSlots.names(ByteArray(15)) }
        assertThrows(IllegalArgumentException::class.java) { MemoryBackupSlots.names(ByteArray(0)) }
    }

    @Test fun boundedReadReturnsEveryByteOfASmallOrMultiBlockStreamAndNothingForAnEmptyOne() {
        assertEquals(0, MemoryBackupSlots.boundedRead(ByteArrayInputStream(ByteArray(0))).size)
        val big = ByteArray(20_000) { (it % 251).toByte() }
        assertArrayEquals(big, MemoryBackupSlots.boundedRead(ByteArrayInputStream(big)))
    }

    @Test fun aStreamThatReadsZeroBytesIsRefusedInsteadOfLoopingForever() {
        val stuck = object : InputStream() {
            override fun read(): Int = 0
            override fun read(b: ByteArray): Int = 0
        }
        assertThrows(IllegalStateException::class.java) { MemoryBackupSlots.boundedRead(stuck) }
    }

    @Test fun aSnapshotWithAnUnknownVersionOrFormatIsRefusedBeforeAnyProviderAccess() {
        var touched = false
        val read: (String) -> ByteArray? = { touched = true; null }
        val write: (String, ByteArray) -> Unit = { _, _ -> touched = true }
        val badVersion = JSONObject(json(1)).put("version", 3).toString()
        val badFormat = JSONObject(json(1)).put("format", "other").toString()
        val explicitInV1 = JSONObject(json(1)).put(ExplicitMemoryBackup.FIELD, JSONObject()).toString()
        val noSessions = JSONObject(json(1)).apply { remove("sessions") }.toString()
        listOf(badVersion, badFormat, explicitInV1, noSessions).forEach { bad ->
            assertThrows(IllegalArgumentException::class.java) { save(bad, read, write) }
        }
        assertFalse(touched)
    }

    @Test fun theNewestReadableSlotIsKeptAndTheOtherOneIsOverwritten() {
        val (a, b) = MemoryBackupSlots.names(salt)
        val files = mutableMapOf(a to sealed(5), b to sealed(3))
        val keptA = files.getValue(a).clone()
        val written = mutableListOf<String>()
        assertTrue(save(json(6), files::get, store(files, written)))
        assertEquals(listOf(b), written)
        assertArrayEquals(keptA, files.getValue(a))
        assertEquals(json(6), opened(files.getValue(b)))
    }

    @Test fun aCorruptSlotIsNeverTreatedAsTheLatestGoodCopy() {
        val (a, b) = MemoryBackupSlots.names(salt)
        val files = mutableMapOf(a to ByteArray(64) { 7 }, b to sealed(2))
        val keptB = files.getValue(b).clone()
        val written = mutableListOf<String>()
        assertTrue(save(json(3), files::get, store(files, written)))
        assertEquals(listOf(a), written)
        assertArrayEquals(keptB, files.getValue(b))
        assertEquals(json(3), opened(files.getValue(a)))
    }

    /** It is spared once, because it cannot be judged, and gives way as soon as a proven copy stands beside it. */
    @Test fun aSlotSealedForAnotherSaltDoesNotCountAsACurrentBackup() {
        val (a, b) = MemoryBackupSlots.names(salt)
        val files = mutableMapOf(a to sealed(9, ByteArray(16) { 3 }))
        val written = mutableListOf<String>()
        assertTrue(save(json(1), files::get, store(files, written)))
        assertEquals(listOf(b), written)
        assertEquals(json(1), opened(files.getValue(b)))
        assertTrue(save(json(2), files::get, store(files, written)))
        assertEquals(listOf(b, a), written)
        assertEquals(json(2), opened(files.getValue(a)))
    }

    @Test fun aProviderThatDoesNotKeepTheWriteReportsFailure() {
        val written = mutableListOf<String>()
        assertFalse(save(json(1), { null }) { n, _ -> written += n })
        assertEquals(listOf(MemoryBackupSlots.names(salt)[0]), written)
    }
}
