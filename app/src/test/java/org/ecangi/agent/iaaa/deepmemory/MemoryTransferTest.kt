package org.ecangi.agent.iaaa.deepmemory

import java.io.File
import javax.crypto.KeyGenerator
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.schedule.ScheduleStore
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MemoryTransferTest {
    @get:Rule val tmp = TemporaryFolder()
    private val settings = object : BackupExtras.SettingsAccess {
        override fun read(store: String, key: String): Any? = null
        override fun writeIfAbsent(store: String, key: String, value: Any) = error("unexpected setting")
    }

    @Test fun remindersSurviveAChangeOfDeviceKey() {
        val old = tmp.newFolder()
        val fresh = tmp.newFolder()
        fun newKey() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val firstKey = newKey()
        val secondKey = newKey()
        try {
            DeviceKey.override = { firstKey }
            val original = ScheduleStore(File(old, "schedules.json")).add(false, "2030-04-05T10:20", "Synthetic reminder")
            val payload = BackupExtras.export(BackupExtras.Stores.of(old, settings)).toString()
            val pass = "fixture transfer".toCharArray()
            val salt = MemoryCrypto.newSalt()
            val archive = MemoryBackup.seal(MemoryCrypto.passphraseKey(pass, salt), salt, payload)
            assertTrue(old.deleteRecursively())
            DeviceKey.override = { secondKey }
            val dest = BackupExtras.Stores.of(fresh, settings)
            fun restore(bytes: ByteArray, password: CharArray) {
                val restored = MemoryBackup.openBytes(bytes, password)
                BackupExtras.restore(dest, requireNotNull(BackupExtras.parse(JSONObject(restored))))
            }
            val schedules = ScheduleStore(File(fresh, "schedules.json"))
            val existing = schedules.add(false, "2030-05-05T09:15", "Already here")
            val before = File(fresh, "schedules.json").readBytes()
            for ((data, password) in listOf(archive to "wrong".toCharArray(), archive.copyOf(archive.size - 5) to pass,
                archive.clone().apply { this[lastIndex] = (last().toInt() xor 1).toByte() } to pass)) {
                assertThrows(Exception::class.java) { restore(data, password) }
                assertArrayEquals(before, File(fresh, "schedules.json").readBytes())
            }
            restore(archive, pass)
            assertEquals(existing, schedules.get(existing.id))
            val moved = requireNotNull(schedules.get(original.id)) { "Reminder missing after encrypted transfer" }
            assertEquals(ScheduleStore.encode(original).toString(), ScheduleStore.encode(moved).toString())
        } finally {
            DeviceKey.override = null
        }
    }

    @Test fun deletionOnlyBackupRequiresRestore() {
        val explicit = SovereignMemory.Snapshot(emptyList(), emptyList(), setOf("old-note"))
        val root = JSONObject().put("format", "eagle-memory").put("version", 2)
            .put(ExplicitMemoryBackup.FIELD, ExplicitMemoryBackup.encode(explicit))
        assertFalse(MemoryRestoreInput.parse(root.toString()).empty)
    }
}
