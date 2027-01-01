package org.ecangi.agent.e2e

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.ecangi.agent.iaaa.schedule.ScheduleStore
import org.ecangi.agent.iaaa.schedule.ScheduledWorker
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MemoryTransferDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val password = "synthetic transfer pass"
    private val archive get() = File(context.cacheDir, "transfer-fixture.eagle")
    private val witness get() = File(context.cacheDir, "previous-device.probe")

    private fun fixture() = JSONObject("""{
        "format":"eagle-memory","version":2,
        "facts":[{"id":"fact-one","text":"Synthetic fact","kind":"FACT","created":1,"updated":2}],
        "summaries":{"session-one":{"covered":4,"text":"Synthetic summary"}},
        "sessions":[{"id":"session-one","title":"Chat","messages":[{"role":"user","content":"Fixture chat","timestamp":2}],"updatedAt":2}],
        "projects":[{"id":"project-one","name":"Fixture","objective":"Fixture objective","entries":[],"history":[]}],
        "explicit_notes":{"active":[{"id":"lesson-one","key":"lesson: fixture","value":"Show dates","timestamp":1},
        {"id":"note-one","key":"fixture","value":"Fixture note","timestamp":2}],
        "trash":[{"id":"trash-one","key":"old","value":"Old note","timestamp":3}],"deleted":["deleted-one"]},
        "extras":{"v":1,"usage":{"2026-04-05":{"calls":1,"input":2,"cached":3,"output":4}},
        "events":[{"time":1,"kind":"TOOL_FAILURE","key":"fixture","example":"sample"}],"decisions":{"fixture":"LATER"},
        "settings":[{"store":"eagle_approved_avatar_ui","key":"selected","value":"LEO"}]}}""").apply {
        val sessions = getJSONArray("sessions")
        val longMessage = "synthetic text ".repeat(630)
        for (i in 2..300) sessions.put(JSONObject().put("id", "session-$i").put("title", "Fixture $i")
            .put("updatedAt", i).put("messages", JSONArray().put(JSONObject().put("role", "user")
                .put("content", "$i $longMessage").put("timestamp", i))))
        getJSONObject("extras").put("sources", JSONArray().put(JSONObject().put("sourceId", "src").put("url", "https://example.org/fixture")
            .put("fetchedAt", 1).put("httpCode", 200).put("contentHash", "a".repeat(64)).put("contentLength", 5)))
    }

    private fun canonical(value: Any): String = when (value) {
        is JSONObject -> value.keys().asSequence().sorted().joinToString(",", "{", "}") { JSONObject.quote(it) + ":" + canonical(value.get(it)) }
        is JSONArray -> (0 until value.length()).joinToString(",", "[", "]") { canonical(value.get(it)) }
        is String -> JSONObject.quote(value)
        else -> value.toString()
    }

    private fun content(file: File) = JSONObject(MemoryBackup.openBytes(file.readBytes(), password.toCharArray())).apply { remove("exported") }

    @Test fun encryptedTransferAcrossReinstall() = runBlocking<Unit> {
        val phase = InstrumentationRegistry.getArguments().getString("transferPhase")
        assumeNotNull(phase) // The dedicated host test supplies both phases and checks their execution.
        DeviceKey.init(context)
        val key = requireNotNull(DeviceKey.get())
        val store = ScheduledWorker.store(context)
        when (phase) {
            "export" -> {
                val salt = MemoryCrypto.newSalt()
                val seed = File(context.cacheDir, "transfer-seed.eagle")
                seed.writeBytes(MemoryBackup.seal(MemoryCrypto.passphraseKey(password.toCharArray(), salt), salt, fixture().toString()))
                assertTrue(MemoryBackup.restore(context, Uri.fromFile(seed), password.toCharArray()).contains("verified"))
                store.add(false, "2035-04-05T10:00", "Synthetic reminder")
                MemoryBackup.exportTransfer(context, Uri.fromFile(archive), password.toCharArray())
                assertTrue("archive must exceed the CursorWindow threshold", archive.length() > 2L * 1024 * 1024)
                android.util.Log.i("EagleTransferTest", "synthetic sealed archive bytes: ${archive.length()}")
                val data = content(archive)
                assertEquals(300, data.getJSONArray("sessions").length())
                for (section in listOf("facts", "projects")) assertEquals(section, 1, data.getJSONArray(section).length())
                val notes = data.getJSONObject("explicit_notes")
                assertEquals(2, notes.getJSONArray("active").length())
                assertEquals(1, notes.getJSONArray("trash").length())
                assertEquals(1, notes.getJSONArray("deleted").length())
                assertEquals(1, data.getJSONObject("summaries").length())
                val extras = data.getJSONObject("extras")
                for (section in listOf("sources", "events", "schedules")) assertEquals(section, 1, extras.getJSONArray(section).length())
                assertTrue(extras.getJSONArray("settings").length() >= 1)
                assertEquals(1, extras.getJSONObject("usage").length())
                assertEquals(1, extras.getJSONObject("decisions").length())
                witness.writeBytes(MemoryCrypto.seal(key, "fixture".toByteArray()))
            }
            "restore" -> {
                assertTrue(store.transferSnapshot().isEmpty())
                assertTrue(runCatching { MemoryCrypto.open(key, witness.readBytes()) }.isFailure)
                val expected = content(archive)
                assertTrue(MemoryBackup.restore(context, Uri.fromFile(archive), password.toCharArray(), transfer = true).contains("verified"))
                val actual = File(context.cacheDir, "reopened-transfer.eagle")
                MemoryBackup.exportTransfer(context, Uri.fromFile(actual), password.toCharArray())
                assertEquals(canonical(expected), canonical(content(actual)))
                val held = store.transferSnapshot().single()
                assertTrue(held.enabled)
                assertNull(ScheduledWorker.nextRun(held, java.time.LocalDateTime.now()))
                store.approveTransferred(setOf(held.id))
                assertNotNull(ScheduledWorker.nextRun(requireNotNull(store.get(held.id)), java.time.LocalDateTime.now()))
            }
            "sigkill-write" -> {
                // On a dedicated emulator only. The host kills this process after the uncommitted writes.
                val directory = File(context.cacheDir, "transfer-sigkill-db").also { it.mkdirs() }
                val db = org.ecangi.agent.iaaa.deepmemory.FactDatabase.openPort(directory, key)
                db.exec("INSERT OR REPLACE INTO meta(k, v) VALUES('before', 'kept')", emptyArray())
                db.transaction {
                    db.exec("INSERT OR REPLACE INTO meta(k, v) VALUES('during', 'uncommitted')", emptyArray())
                    assertEquals("uncommitted", db.query("SELECT v FROM meta WHERE k = 'during'", emptyArray()).single()[0])
                    java.io.FileOutputStream(File(context.cacheDir, "transfer-sigkill.ready")).use {
                        it.write(android.os.Process.myPid().toString().toByteArray()); it.fd.sync()
                    }
                    // Real SIGKILL arrives from the host; returning from this block is always a failure.
                    java.util.concurrent.CountDownLatch(1).await()
                    fail("host did not kill the process during the transaction")
                }
            }
            "sigkill-verify" -> {
                val directory = File(context.cacheDir, "transfer-sigkill-db")
                val db = org.ecangi.agent.iaaa.deepmemory.FactDatabase.openPort(directory, key)
                assertEquals("ok", db.query("PRAGMA integrity_check", emptyArray()).single()[0])
                assertEquals("kept", db.query("SELECT v FROM meta WHERE k = 'before'", emptyArray()).single()[0])
                assertTrue(db.query("SELECT v FROM meta WHERE k = 'during'", emptyArray()).isEmpty())
            }
            else -> fail("Unknown transfer phase")
        }
    }
}
