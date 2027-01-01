package org.ecangi.agent.iaaa.deepmemory

import java.io.File
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Independent audit: previous recoverable copies must survive repeated or interrupted operations. */
class AuditDotBackupRetentionTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun aPreviouslyRetiredFileIsNotOverwritten() {
        val live = File(tmp.root, "chat_sessions.json").apply { writeText("second-legacy-memory") }
        val earlier = File(tmp.root, live.name + ".migrated-fixed").apply { writeText("earlier-recoverable-memory") }
        runCatching { SecureJson.retireLegacy(live, ".migrated-fixed") }
        assertEquals("earlier-recoverable-memory", earlier.readText())
    }

    @Test fun retryAfterAnInterruptedDayMarkerPreservesTheExistingHistoricalCopy() {
        val id = KeyWrap.random(BackupEnvelope.ID_BYTES)
        val key = KeyWrap.newKey()
        val code = RecoveryCode.create()
        val header = BackupEnvelope.Header(id, listOf(KeyWrap.wrap(id, Credential.CODE_ONE,
            checkNotNull(RecoveryCode.normalize(code.toCharArray())), key)))
        fun sealed(time: Long) = MemoryBackupSlots.sealed(key, header, JSONObject().put("format", "eagle-memory")
            .put("version", 1).put("exported", time).put("facts", JSONArray()).put("summaries", JSONObject())
            .put("sessions", JSONArray()).toString())
        val day = LocalDate.of(2026, 12, 24)
        val name = BackupHistory.name(id, day)
        val old = sealed(1)
        val data = mutableMapOf(name to old.copyOf())
        val place = object : MemoryBackupSlots.Place {
            override val keepsDays = true
            override fun names() = data.keys.toSet()
            override fun read(name: String) = data[name]
            override fun write(name: String, bytes: ByteArray) { data[name] = bytes.copyOf(1) }
            override fun delete(name: String) { data.remove(name) }
        }
        runCatching { BackupHistory.keep(id, sealed(2), place, day) }
        assertArrayEquals("historical backup must stay recoverable", old, data[name])
    }
}
