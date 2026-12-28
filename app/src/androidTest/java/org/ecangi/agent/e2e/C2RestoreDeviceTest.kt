package org.ecangi.agent.e2e

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.iaaa.UsageLedger
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.deepmemory.VaultQuarantine
import org.ecangi.agent.iaaa.deepmemory.VaultRouting
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate
import java.util.UUID

/**
 * C2 on the emulator: the real restore, the real SQLite vault and Keystore key, with faults injected into the real
 * database and the restore interrupted between a store write and its checkpoint. Synthetic data only.
 */
@RunWith(AndroidJUnit4::class)
class C2RestoreDeviceTest {
    private val ctx: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val tag = UUID.randomUUID().toString().take(8)
    private val pass = "c2-test-passphrase"
    private val day by lazy {
        // The fixture date must not collide with a day restored by another test in this process.
        val existing = UsageLedger(File(ctx.filesDir, "usage.json")).exportDays()
        generateSequence(LocalDate.of(2019, 1, 1)) { it.minusDays(1) }
            .first { !existing.has(it.toString()) }
    }
    private val db get() = ctx.getDatabasePath(VaultRouting.DATABASE).path

    @After fun tearDown() {
        MemoryBackup.afterStage = null
        MemoryBackup.holdIfPending(ctx)
        SQLiteDatabase.openDatabase(db, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL("DROP TRIGGER IF EXISTS c2_fault") }
    }

    private fun json(): String = """{"format":"eagle-memory","version":2,"exported":1,
        "facts":[{"id":"c2f-$tag","text":"c2 synthetic fact $tag","kind":"FACT","source":"chat","created":1,"updated":1}],
        "summaries":{"c2s-$tag":{"covered":4,"text":"c2 summary $tag"}},
        "sessions":[{"id":"c2s-$tag","title":"c2 $tag","messages":[{"role":"user","content":"c2 message $tag","timestamp":7}],"updatedAt":7}],
        "projects":[],
        "explicit_notes":{"active":[{"id":"c2n-$tag","key":"c2 key","value":"c2 value $tag","timestamp":1}],"trash":[]},
        "extras":{"v":1,"usage":{"$day":{"calls":5,"input":0,"cached":0,"output":0}},"sources":[],"events":[],"decisions":{"c2d-$tag":"LATER"},"settings":[]}}"""

    private fun backup(bytes: ByteArray = sealed()): Uri =
        Uri.fromFile(File(ctx.cacheDir, "c2-$tag-${UUID.randomUUID()}.eagle").apply { writeBytes(bytes) })

    private fun sealed(): ByteArray {
        val salt = MemoryCrypto.newSalt()
        return MemoryBackup.seal(MemoryCrypto.passphraseKey(pass.toCharArray(), salt), salt, json())
    }

    private fun restore(uri: Uri) = runBlocking { MemoryBackup.restore(ctx, uri, pass.toCharArray()) }
    private fun factCount() = DeepMemory.facts(ctx).all(includeTrashed = true).count { it.text == "c2 synthetic fact $tag" }
    private fun messageCount() = ChatHistoryManager.loadSessions(ctx).filter { it.id == "c2s-$tag" }.sumOf { s -> s.messages.count { it.content == "c2 message $tag" } }
    private fun vaultRows(): Map<String, List<Byte>> = SQLiteDatabase.openDatabase(db, null, SQLiteDatabase.OPEN_READONLY).use { d ->
        d.rawQuery("SELECT name, body FROM docs", null).use { c -> buildMap { while (c.moveToNext()) put(c.getString(0), c.getBlob(1).toList()) } }
    }

    @Test fun aRestoreInterruptedAfterAWriteResumesWithoutDuplicatesAndIsVerified() {
        val uri = backup(sealed())
        MemoryBackup.afterStage = { stage -> if (stage == "conversations") throw IllegalStateException("process killed after the write") }
        assertTrue(runCatching { restore(uri) }.exceptionOrNull() is SecureJson.Damaged)
        assertTrue("checkpoint kept", MemoryBackup.restorePending(ctx))
        assertFalse("no automatic backup over a partial restore", runBlocking { MemoryBackup.autoBackup(ctx) })
        MemoryBackup.afterStage = null
        val result = restore(uri)
        assertTrue(result, result.contains("verified"))
        assertFalse(MemoryBackup.restorePending(ctx))
        assertEquals("no duplicate fact", 1, factCount())
        assertEquals("no duplicate message", 1, messageCount())
        assertEquals(5L, UsageLedger(File(ctx.filesDir, "usage.json")).day(day)!!.calls)
        assertEquals("selecting it again changes nothing", 1, restore(uri).let { factCount() })
    }

    @Test fun aRealSqliteWriteFaultStopsTheRestoreKeepsWhatIsThereAndResumes() {
        val uri = backup(sealed())
        MemoryBackup.afterStage = { stage ->
            if (stage == "facts") SQLiteDatabase.openDatabase(db, null, SQLiteDatabase.OPEN_READWRITE).use {
                it.execSQL("CREATE TRIGGER c2_fault BEFORE INSERT ON docs BEGIN SELECT RAISE(ABORT, 'injected disk fault'); END")
            }
        }
        val error = runCatching { restore(uri) }.exceptionOrNull()
        assertTrue("$error", error is SecureJson.Damaged && error.message!!.contains("did not complete"))
        assertTrue(MemoryBackup.restorePending(ctx))
        assertEquals("the stage before the fault is kept", 1, factCount())
        MemoryBackup.afterStage = null
        SQLiteDatabase.openDatabase(db, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL("DROP TRIGGER c2_fault") }
        assertTrue(restore(uri).contains("verified"))
        assertEquals(1, factCount()); assertEquals(1, messageCount())
    }

    @Test fun aDamagedTruncatedOrWrongPassphraseBackupChangesNothing() {
        val good = sealed()
        val before = vaultRows()
        val flipped = good.copyOf().also { it[it.size / 2] = (it[it.size / 2].toInt() xor 0x40).toByte() }
        listOf(backup(flipped), backup(good.copyOf(good.size / 2))).forEach { uri ->
            val e = runCatching { restore(uri) }.exceptionOrNull()
            assertTrue("$e", e is SecureJson.Damaged && e.message!!.contains("Nothing on this phone was changed"))
        }
        val wrong = runCatching { runBlocking { MemoryBackup.restore(ctx, backup(good), "not-the-passphrase".toCharArray()) } }.exceptionOrNull()
        assertTrue("$wrong", wrong is SecureJson.Damaged)
        assertEquals(before, vaultRows())
        assertFalse(MemoryBackup.restorePending(ctx))
        assertEquals(0, factCount())
    }

    @Test fun noOtherWriterCanWriteWhileARestoreRuns() {
        var other: Throwable? = null
        MemoryBackup.afterStage = { stage ->
            if (stage == "facts") {
                val t = Thread { other = runCatching { SecureJson.write(File(ctx.filesDir, "improvement_decisions.json"), """{"v":1,"decisions":{}}""") }.exceptionOrNull() }
                t.start(); t.join(5_000)
            }
        }
        assertTrue(restore(backup(sealed())).contains("verified"))
        assertTrue("refused during the restore: $other", other is SecureJson.Damaged)
        assertNotNull("the restore's own decision is there", SecureJson.vault!!.load("improvement_decisions.json"))
    }

    @Test fun aKeptOldCopyIsMergedOnlyOnRequestAndDeletedOnlyOnRequest() {
        val kept = File(ctx.filesDir, "usage.json.conflict-${System.currentTimeMillis()}")
        kept.writeText("""{"$day":{"calls":9,"input":0,"cached":0,"output":0}}""")
        val item = VaultQuarantine.list().first { it is VaultQuarantine.Item.File && it.file == kept }
        assertEquals("never read as memory by itself", null, UsageLedger(File(ctx.filesDir, "usage.json")).day(day))
        assertTrue(runBlocking { MemoryBackup.importKept(ctx, item) }.contains("verified"))
        assertEquals(9L, UsageLedger(File(ctx.filesDir, "usage.json")).day(day)!!.calls)
        assertTrue("kept until deleted", kept.exists())
        VaultQuarantine.delete(item)
        assertFalse(kept.exists())
    }

    @Test fun anUnverifiedRestoreStaysPendingAcrossARestartAndRecovers() {
        val ledger = UsageLedger(File(ctx.filesDir, "usage.json"))
        val localDay = generateSequence(day.minusDays(1)) { it.minusDays(1) }
            .first { !ledger.exportDays().has(it.toString()) }
        val local = UsageLedger.Day(11, 17, 2, 9, true)
        assertEquals(1, ledger.mergeDays(mapOf(localDay to local)))
        val uri = backup(sealed())
        // 1. Interrupted after the LAST write: still pending, nothing else may write, no automatic backup.
        MemoryBackup.afterStage = { stage -> if (stage == "ledgers and settings") throw IllegalStateException("killed after the last write") }
        assertTrue(runCatching { restore(uri) }.exceptionOrNull() is SecureJson.Damaged)
        assertTrue(MemoryBackup.restorePending(ctx)); assertTrue(SecureJson.restoreHeld)
        assertTrue(runCatching { SecureJson.write(File(ctx.filesDir, "projects.json"), "[]") }.exceptionOrNull() is SecureJson.Damaged)
        // 2. Verification failure: a restored record vanishes after its write (set aside, kept): not reported as restored.
        MemoryBackup.afterStage = { stage -> if (stage == "ledgers and settings") SecureJson.vault!!.setAside("usage.json", "c2 fault injection") }
        val failed = runCatching { restore(uri) }.exceptionOrNull()
        assertTrue("$failed", failed is SecureJson.Damaged && failed.message!!.contains("could not be verified"))
        assertTrue(MemoryBackup.restorePending(ctx))
        // 3. Restart: the hold is recomputed from the durable checkpoint.
        SecureJson.restoreHeld = false
        MemoryBackup.holdIfPending(ctx)
        assertTrue(SecureJson.restoreHeld)
        // 4. Recovery: the same file re-applies every stage, verifies the content and only then commits.
        MemoryBackup.afterStage = null
        assertTrue(restore(uri).contains("verified"))
        assertFalse(MemoryBackup.restorePending(ctx)); assertFalse(SecureJson.restoreHeld)
        assertEquals(5L, UsageLedger(File(ctx.filesDir, "usage.json")).day(day)!!.calls)
        assertEquals("preexisting usage survives even when its entire vault record was set aside", local, ledger.recordedDay(localDay))
        assertEquals(1, factCount()); assertEquals(1, messageCount())
    }

    @Test fun aDecryptableButMalformedBackupChangesNothing() {
        val before = vaultRows()
        val salt = MemoryCrypto.newSalt()
        val malformed = json().replace("\"calls\":5", "\"calls\":5.5")
        val uri = backup(MemoryBackup.seal(MemoryCrypto.passphraseKey(pass.toCharArray(), salt), salt, malformed))
        val e = runCatching { restore(uri) }.exceptionOrNull()
        assertTrue("$e", e is SecureJson.Damaged && e.message!!.contains("Nothing on this phone was changed"))
        assertEquals(before, vaultRows()); assertFalse(MemoryBackup.restorePending(ctx)); assertEquals(0, factCount())
    }

    private val journalFile get() = File(ctx.filesDir, "memory-restore-progress")
    private val baselineFile get() = File(ctx.filesDir, "memory-restore-baseline.enc")

    @Test fun aNewRestoreWhoseBaselineIsLostStaysPendingAndIsNeverCommitted() {
        val uri = backup(sealed())
        MemoryBackup.afterStage = { stage -> if (stage == "conversations") throw IllegalStateException("killed") }
        assertTrue(runCatching { restore(uri) }.exceptionOrNull() is SecureJson.Damaged)
        MemoryBackup.afterStage = null
        assertTrue(journalFile.readText().startsWith("EAGLE-RESTORE-3B "))
        val kept = baselineFile.readBytes()
        baselineFile.delete()                                                        // the mandatory baseline is lost
        val e = runCatching { restore(uri) }.exceptionOrNull()
        assertTrue("$e", e is SecureJson.Damaged && e.message!!.contains("missing"))
        assertTrue("still pending", MemoryBackup.restorePending(ctx)); assertTrue(SecureJson.restoreHeld)
        assertTrue(runCatching { SecureJson.write(File(ctx.filesDir, "projects.json"), "[]") }.exceptionOrNull() is SecureJson.Damaged)
        baselineFile.writeBytes(kept.copyOf(kept.size / 2))                          // or unreadable
        assertTrue(runCatching { restore(uri) }.exceptionOrNull() is SecureJson.Damaged)
        assertTrue(MemoryBackup.restorePending(ctx))
        baselineFile.writeBytes(kept)                                                 // with its baseline it completes
        assertTrue(restore(uri).contains("restored "))
        assertFalse(MemoryBackup.restorePending(ctx)); assertFalse(SecureJson.restoreHeld)
    }

    @Test fun aGenuineLegacyCheckpointStillCompletesWithPresenceOnlyVerification() {
        val uri = backup(sealed())
        MemoryBackup.afterStage = { stage -> if (stage == "conversations") throw IllegalStateException("killed") }
        assertTrue(runCatching { restore(uri) }.exceptionOrNull() is SecureJson.Damaged)
        MemoryBackup.afterStage = null
        // As written by the earlier version: no "B" mark and no baseline file.
        journalFile.writeText(journalFile.readText().replaceFirst("EAGLE-RESTORE-3B ", "EAGLE-RESTORE-3 "))
        baselineFile.delete()
        val result = restore(uri)
        assertTrue(result, result.contains("presence only"))
        assertFalse(MemoryBackup.restorePending(ctx))
        assertEquals(1, factCount()); assertEquals(1, messageCount())
    }

    @Test fun aFactsOnlyBackupStillCapturesAndReadsBackLocalNotesAndReminders() {
        assertTrue(restore(backup(sealed())).contains("verified"))
        val notes = org.ecangi.agent.iaaa.MemoryProvider.getOrInit { File(ctx.filesDir, "sovereign_memory.json") }
        val noteId = "c2n-$tag"
        val reminders = org.ecangi.agent.iaaa.schedule.ScheduleStore(File(ctx.filesDir, "schedules.json"))
        val reminder = reminders.add(false, "2035-04-05T07:30", "c2 local $tag")
        val json = org.json.JSONObject().put("format", "eagle-memory").put("version", 1)
            .put("facts", org.json.JSONArray().put(org.json.JSONObject().put("id", "c2-extra-$tag")
                .put("text", "c2 additional fact $tag").put("kind", "FACT").put("created", 1).put("updated", 1)))
            .toString()
        val salt = MemoryCrypto.newSalt()
        val bytes = MemoryBackup.seal(MemoryCrypto.passphraseKey(pass.toCharArray(), salt), salt, json)
        var inspected = false
        MemoryBackup.afterStage = { stage ->
            if (stage == "applied") {
                val baseline = requireNotNull(org.ecangi.agent.iaaa.deepmemory.MemoryRestoreVerification.Baseline.read(
                    File(ctx.filesDir, "memory-restore-baseline.enc")))
                assertTrue("local note must be included even when backup omits notes", baseline.has("notes", noteId))
                assertTrue("local schedule must be included even when backup omits extras", baseline.has("localSchedules", reminder.id))
                assertTrue("local usage must be captured", baseline.has("usage", day.toString()))
                inspected = true
            }
        }
        val report = restore(backup(bytes))
        assertTrue(report, report.contains("verified"))
        assertTrue(inspected)
        assertTrue(runBlocking { notes.snapshotForBackup().active.any { it.id == noteId } })
        assertEquals(reminder, reminders.transferSnapshot().single { it.id == reminder.id })
        assertEquals(5L, UsageLedger(File(ctx.filesDir, "usage.json")).day(day)!!.calls)
    }
}
