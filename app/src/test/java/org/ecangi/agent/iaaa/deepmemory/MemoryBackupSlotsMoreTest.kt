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
    private val salt = ByteArray(16) { 19 }   // the backup's id, which names its files
    private val header = BackupEnvelope.Header(salt,
        listOf(KeyWrap.wrap(salt, Credential.CODE_ONE, KeyWrap.Derived(key, ByteArray(16), 10_000), key)))

    private fun seal(json: String) = MemoryBackupSlots.sealed(key, header, json)

    /** Seals, then rotates: the two steps of one backup. */
    private fun save(json: String, read: (String) -> ByteArray?, write: (String, ByteArray) -> Unit): Boolean =
        MemoryBackupSlots.save(key, header, seal(json), object : MemoryBackupSlots.Place {
            override val keepsDays = false
            override fun names() = emptySet<String>()
            override fun read(name: String) = read(name)
            override fun write(name: String, bytes: ByteArray) = write(name, bytes)
            override fun delete(name: String) = Unit
        })

    private fun json(time: Long): String = JSONObject().put("format", "eagle-memory").put("version", 1)
        .put("exported", time).put("facts", JSONArray()).put("summaries", JSONObject()).put("sessions", JSONArray())
        .toString()

    private fun store(files: MutableMap<String, ByteArray>, written: MutableList<String>) =
        { n: String, bytes: ByteArray -> written += n; files[n] = bytes; Unit }

    private fun opened(bytes: ByteArray) = String(BackupEnvelope.openWithKey(key, bytes), Charsets.UTF_8)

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
        val files = mutableMapOf(a to seal(json(5)), b to seal(json(3)))
        val keptA = files.getValue(a).clone()
        val written = mutableListOf<String>()
        assertTrue(save(json(6), files::get, store(files, written)))
        assertEquals(listOf(b), written)
        assertArrayEquals(keptA, files.getValue(a))
        assertEquals(json(6), opened(files.getValue(b)))
    }

    @Test fun aCorruptSlotIsNeverTreatedAsTheLatestGoodCopy() {
        val (a, b) = MemoryBackupSlots.names(salt)
        val files = mutableMapOf(a to ByteArray(64) { 7 }, b to seal(json(2)))
        val keptB = files.getValue(b).clone()
        val written = mutableListOf<String>()
        assertTrue(save(json(3), files::get, store(files, written)))
        assertEquals(listOf(a), written)
        assertArrayEquals(keptB, files.getValue(b))
        assertEquals(json(3), opened(files.getValue(a)))
    }

    @Test fun aSlotSealedForAnotherSaltDoesNotCountAsACurrentBackup() {
        val (a, _) = MemoryBackupSlots.names(salt)
        val files = mutableMapOf(a to MemoryBackup.seal(key, ByteArray(16) { 3 }, json(9)))
        val written = mutableListOf<String>()
        assertTrue(save(json(1), files::get, store(files, written)))
        assertEquals(listOf(a), written)
        assertEquals(json(1), opened(files.getValue(a)))
    }

    @Test fun aProviderThatDoesNotKeepTheWriteReportsFailure() {
        val written = mutableListOf<String>()
        assertFalse(save(json(1), { null }) { n, _ -> written += n })
        assertEquals(listOf(MemoryBackupSlots.names(salt)[0]), written)
    }

    /** A provider that gives one file under two names: said at the first copy, and the good one is never written over. */
    @Test fun twoNamesOfOneFileAreNoticedAndTheOnlyGoodCopyStays() {
        var file: ByteArray? = null
        var writes = 0
        val write = { _: String, bytes: ByteArray -> writes++; file = bytes }
        assertFalse("not two copies", save(json(1), { file }, write))
        val good = checkNotNull(file).clone()
        assertThrows(IllegalStateException::class.java) { save(json(2), { file }, write) }
        assertEquals(1, writes)
        assertArrayEquals(good, file)
    }
}
