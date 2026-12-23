package org.ecangi.agent.iaaa.deepmemory

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.components.RecoveryActions
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.SecretKey

/**
 * MR-01: Eagle dies at every single step of the recovery from a lost key, one step per round, through the app's own
 * code. After each death it starts again, and the old files, the copies and finally every record are compared.
 */
class LostKeyInterruptionTest {
    @get:Rule val tmp = TemporaryFolder()

    /** Not an Exception, so nothing in the app can catch it and tidy up. */
    private class Died(at: String) : Error(at)

    private class Safe : KeySafe {
        var key: SecretKey? = null
        override fun look() = KeySafe.Found(key)
        override fun create(): SecretKey = KeyWrap.newKey().also { key = it }
    }

    private fun closeMemory() {
        SecureJson.vault = null
        SecureJson.unavailableRoot = null
        SecureJson.vaultDamaged = false
        SecureJson.vaultAuthority = false
        SecureJson.vaultForeign = false
        SecureJson.unresolved = emptySet()
        SecureJson.acknowledgedAt = 0
        SecureJson.setAside = null
        SecureJson.restoreHeld = false
        SecureJson.restoring = false
        SecureJson.restoreWriter.remove()
        DeepMemory.reopen()
    }

    private val hash = "ab".repeat(32)
    private val fixture = """{"format":"eagle-memory","version":2,"exported":1,
        "facts":[{"id":"f1","text":"Synthetic fact one","kind":"FACT","created":1,"updated":2},
        {"id":"f2","text":"معلومة تجريبية","kind":"PROFILE","created":3,"updated":4}],
        "summaries":{"s1":{"covered":4,"text":"Synthetic summary"}},
        "sessions":[{"id":"s1","title":"Chat","messages":[{"role":"user","content":"مرحبا","timestamp":2},
        {"role":"assistant","content":"Hello","timestamp":3}],"updatedAt":3}],
        "projects":[{"id":"p1","name":"Fixture","objective":"Objective","entries":[],"history":[]}],
        "explicit_notes":{"active":[{"id":"n1","key":"fixture","value":"Note","timestamp":2}],
        "trash":[{"id":"n2","key":"old","value":"Old","timestamp":3}],"deleted":["n3"]},
        "extras":{"v":1,"usage":{"2026-04-05":{"calls":1,"input":2,"cached":3,"output":4}},
        "sources":[{"sourceId":"src1","url":"https://example.org/a","fetchedAt":5,"httpCode":200,
        "contentHash":"$hash","contentLength":9}],
        "events":[],"decisions":{"TOOL_FAILURE:x":"APPROVED"},"settings":[],
        "learning":{"v":1,"days":{"2025-01-02":{"parts":{"NIGHT":1},"tools":{"dial":{"worked":1,"failed":0,
        "declined":2}}}},"rulings":{}}}}"""

    private inner class Round(name: String) {
        val root: File = tmp.newFolder(name)
        val phone = FakePhone(root)
        val safe = Safe()
        /** The phone's database, which goes aside with its file. */
        private var vault = InMemoryVault(phone.filesDir)
        private var databasesAside = 0
        lateinit var code: String
        lateinit var copy: ByteArray
        lateinit var records: String
        lateinit var sealed: Map<String, List<Byte>>
        lateinit var copies: Map<String, List<Byte>>

        /** A new process: nothing held in memory survives, then the first thing the app does at a start. */
        fun restart(): Boolean {
            LostKeyRecovery.at = {}
            MemoryBackup.afterStage = null
            return startAgain()
        }

        fun startAgain(): Boolean {
            phone.start(safe)
            closeMemory()
            val ready = LostKeyRecovery.resume(phone)   // as VaultInstaller.install does, before any store is opened
            if (!ready) { SecureJson.unavailableRoot = phone.filesDir; return false }
            val aside = phone.filesDir.listFiles().orEmpty().count { File(it, "databases/eagle_vault.db").isFile }
            if (aside > databasesAside) { databasesAside = aside; vault = InMemoryVault(phone.filesDir) }
            MemoryBackup.holdIfPending(phone)
            VaultInstaller.installWith(phone.filesDir) { VaultInstaller.Opened(vault, false) }
            return true
        }

        private fun content(dir: File, skip: (File) -> Boolean = { false }) = dir.walkTopDown().onEnter { !skip(it) }
            .filter { it.isFile }.associate { it.relativeTo(dir).path to it.readBytes().toList() }

        fun copiesNow() = content(File(phone.filesDir, "memory-backups"))

        suspend fun fill() {
            restart()
            val salt = MemoryCrypto.newSalt()
            val seed = MemoryBackup.seal(MemoryCrypto.passphraseKey("seed".toCharArray(), salt), salt, fixture)
            assertTrue(MemoryBackup.restoreBytes(phone, seed, "seed".toCharArray()).contains("verified"))
            code = RecoveryActions.newCode(phone, Credential.CODE_ONE)
            RecoveryActions.newCode(phone, Credential.CODE_TWO)
            copy = newest()
            records = canonical(copy)
        }

        fun newest() = checkNotNull(BackupLedger(phone).phone.newest()).readBytes()

        fun canonical(backup: ByteArray): String =
            text(JSONObject(MemoryBackup.openBytes(backup, code.toCharArray())).apply { remove("exported") })

        /** Databases as on a phone, a store outside memory, and then Android loses the key. */
        fun loseKey() {
            File(phone.noBackupFilesDir, "radar_state.json")
                .writeBytes(MemoryCrypto.seal(checkNotNull(safe.key), "radar".toByteArray()))
            listOf("eagle_facts.db", "eagle_facts.db-wal", "facts-key.enc")
                .forEach { File(phone.noBackupFilesDir, it).writeText(it) }
            val databases = checkNotNull(phone.getDatabasePath("eagle_vault.db").parentFile).apply { mkdirs() }
            listOf("eagle_vault.db", "eagle_vault.db-wal").forEach { File(databases, it).writeText(it) }
            copies = copiesNow()
            safe.key = null
            restart()
            sealed = content(phone.filesDir) { it.name == "memory-backups" }.filterKeys { "created" !in it }
                .mapKeys { "files/${it.key}" } + content(phone.noBackupFilesDir).mapKeys { "no-backup/${it.key}" } +
                content(databases).mapKeys { "databases/${it.key}" }
            assertNull(DeviceKey.get())
            assertTrue(DeviceKey.lost)
        }

        fun prepare() = LostKeyRecovery.prepare(phone, copy, code.toCharArray())

        /** Every file the lost key sealed is there byte for byte, in one folder, and no copy was touched. */
        fun nothingLost() {
            val folder = phone.filesDir.listFiles().orEmpty().single { it.name.startsWith("lost-key-") }
            assertEquals(sealed, content(folder))
            assertTrue(checkNotNull(phone.getSharedPreferences("deepmemory", 0)
                .getString("recovery_ring_of_lost_key", null)).contains("CODE_TWO"))
            assertEquals(copies, copiesNow())
        }

        suspend fun nothingClaimed() {
            assertFalse(MemoryBackup.autoBackup(phone, everywhere = true))
            assertEquals(BackupProblem.RESTORE_PENDING, RecoveryActions.view(phone).problem)
            assertTrue(Missing.BACKUP_WORKS in RecoveryActions.view(phone).missing)
            assertEquals(copies, copiesNow())
        }

        suspend fun recovered() {
            assertTrue(MemoryBackup.restoreBytes(phone, copy, code.toCharArray()).contains("verified"))
            assertFalse(MemoryBackup.held(phone))
            assertEquals(setOf(Credential.CODE_ONE, Credential.CODE_TWO),
                RecoveryKeyring.of(phone).state()?.credentials)
            MemoryBackup.autoBackup(phone, everywhere = true)
            assertNull(BackupLedger(phone).problem)
            assertFalse("automatic copies go on", copies == copiesNow())
            assertEquals(records, canonical(newest()))
        }
    }

    private fun text(value: Any): String = when (value) {
        is JSONObject -> value.keys().asSequence().sorted()
            .joinToString(",", "{", "}") { JSONObject.quote(it) + ":" + text(value.get(it)) }
        is JSONArray -> (0 until value.length()).map { text(value.get(it)) }.sorted().joinToString(",", "[", "]")
        else -> JSONObject.quote("$value")
    }

    @After fun stop() {
        LostKeyRecovery.at = {}
        MemoryBackup.afterStage = null
        closeMemory()
        FakePhone.stop()
    }

    /** The names of all steps, from a preparation and a restore that nothing interrupts. */
    private suspend fun steps(): Pair<List<String>, List<String>> {
        val whole = Round("whole").apply { fill(); loseKey() }
        val preparing = mutableListOf<String>()
        val restoring = mutableListOf<String>()
        LostKeyRecovery.at = { preparing += it }
        whole.prepare()
        whole.restart()
        whole.nothingLost()
        whole.nothingClaimed()
        MemoryBackup.afterStage = { restoring += it }
        whole.recovered()
        whole.nothingLostAfterwards()
        return preparing to restoring
    }

    private fun Round.nothingLostAfterwards() {
        copies = copiesNow()
        nothingLost()
    }

    @Test fun deathAtAnyStepOfThePreparationLosesNothingAndIsFinishedAtTheNextStart() = runBlocking {
        val (preparing, _) = steps()
        assertTrue("$preparing", preparing.containsAll(
            listOf("files:1", "no-backup:1", "databases:1", "databases:2", "ring", "key", "new-key")))
        preparing.forEachIndexed { n, step ->
            val r = Round("p$n").apply { fill(); loseKey() }
            LostKeyRecovery.at = { if (it == step) throw Died(it) }
            assertEquals(step, runCatching { r.prepare() }.exceptionOrNull()?.message)
            // It dies again while finishing at the next start: memory stays closed, and the start after that goes on.
            LostKeyRecovery.at = { if (it == "new-key") throw Died(it) }
            assertFalse(step, r.startAgain())
            assertTrue(step, r.restart())
            assertFalse(DeviceKey.lost)
            r.nothingLost()
            r.nothingClaimed()
            r.recovered()
            r.nothingLostAfterwards()
        }
    }

    @Test fun deathAtAnyStepOfTheRestoreIsFinishedByTheSameCopy() = runBlocking {
        val (_, restoring) = steps()
        assertEquals(listOf("facts", "summaries", "conversations", "projects", "explicit notes", "ledgers and settings",
            "applied", "verified", "committed"), restoring)
        restoring.forEachIndexed { n, step ->
            val r = Round("r$n").apply { fill(); loseKey(); prepare(); restart() }
            MemoryBackup.afterStage = { if (it == step) throw Died(it) }
            assertEquals(step, runCatching { MemoryBackup.restoreBytes(r.phone, r.copy, r.code.toCharArray()) }
                .exceptionOrNull()?.message)
            r.restart()
            r.nothingLost()
            r.nothingClaimed()
            r.recovered()
        }
    }

    /** An older restore had stopped half way when the key was lost: its mark must not make the new one skip records. */
    @Test fun aRestoreThatWasUnfinishedWhenTheKeyWasLostIsNotContinuedOverTheNewMemory() = runBlocking {
        val r = Round("half").apply { fill() }
        MemoryBackup.afterStage = { if (it == "conversations") throw Died(it) }
        runCatching { MemoryBackup.restoreBytes(r.phone, r.copy, r.code.toCharArray()) }
        r.loseKey()
        assertTrue(MemoryBackup.restorePending(r.phone))
        r.prepare()
        r.restart()
        assertFalse(MemoryBackup.restorePending(r.phone))
        r.nothingLost()
        r.recovered()
    }

    @Test fun aWrongSecretOrAnUnencryptedFileMovesNothing() = runBlocking {
        val r = Round("refused").apply { fill(); loseKey() }
        val plain = fixture.toByteArray()
        listOf(r.copy to RecoveryCode.create(), plain to r.code, r.copy.copyOf(r.copy.size - 3) to r.code)
            .forEach { (file, secret) ->
                assertTrue(runCatching { LostKeyRecovery.prepare(r.phone, file, secret.toCharArray()) }.isFailure)
            }
        assertFalse(LostKeyRecovery.unfinished(r.phone))
        assertTrue(r.phone.filesDir.listFiles().orEmpty().none { it.name.startsWith("lost-key-") })
        assertEquals(r.copies, r.copiesNow())
        assertTrue(DeviceKey.lost)
    }

    @Test fun aSafeThatDoesNotAnswerIsNeverTakenForALostKey() {
        val phone = FakePhone(tmp.root)
        val key = KeyWrap.newKey()
        var answers = true
        phone.start(object : KeySafe {
            override fun look() = if (answers) KeySafe.Found(key) else null
            override fun create(): SecretKey = error("never while a key exists")
        })
        answers = false
        assertNull(DeviceKey.get())
        assertFalse(DeviceKey.lost)
        answers = true
        assertEquals(key, DeviceKey.get())
    }

    @Test fun anUnreadableJournalStillSaysThatRecoveryIsUnfinished() {
        File(tmp.root, "eagle_lost_key_recovery").writeText("?")
        val journal = LostKeyJournal(tmp.root)
        assertEquals(LostKeyJournal.Phase.AWAITING_RESTORE, journal.read()?.phase)
        val step = LostKeyJournal.Step(LostKeyJournal.Phase.MOVING, 12, nothingToRestore = true)
        journal.write(step)
        assertEquals(step, journal.read())
        journal.clear()
        assertNull(journal.read())
    }
}
