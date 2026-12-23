package org.ecangi.agent.e2e

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.components.RecoveryActions
import org.ecangi.agent.iaaa.deepmemory.BackupEnvelope
import org.ecangi.agent.iaaa.deepmemory.BackupLedger
import org.ecangi.agent.iaaa.deepmemory.BackupProblem
import org.ecangi.agent.iaaa.deepmemory.BackupTarget
import org.ecangi.agent.iaaa.deepmemory.BackupWorker
import org.ecangi.agent.iaaa.deepmemory.Credential
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.ecangi.agent.iaaa.deepmemory.LostKeyRecovery
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.ecangi.agent.iaaa.deepmemory.Missing
import org.ecangi.agent.iaaa.deepmemory.RecoveryKeyring
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The owner's acceptance cases on a real Android, one phase per app process: test-memory-transfer.sh uninstalls the
 * app, removes its key, kills it and changes the phone's lock between them. Only synthetic records and secrets.
 */
@RunWith(AndroidJUnit4::class)
class MemoryRecoveryDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val forgotten = "a passphrase he forgets"
    private fun shared(name: String) = File(context.cacheDir, name)
    private val copy get() = shared("recovery-copy.eagle")
    private val expected get() = shared("recovery-expected.json")
    private fun code(n: Int) = shared("recovery-code-$n").readText()

    private fun fixture() = JSONObject("""{"format":"eagle-memory","version":2,
        "facts":[{"id":"f1","text":"Synthetic fact one","kind":"FACT","created":1,"updated":2},
        {"id":"f2","text":"معلومة تجريبية","kind":"PROFILE","created":3,"updated":4}],
        "summaries":{"s1":{"covered":4,"text":"Synthetic summary"}},
        "sessions":[{"id":"s1","title":"Chat","messages":[{"role":"user","content":"مرحبا","timestamp":2},
        {"role":"assistant","content":"Hello","timestamp":3}],"updatedAt":3}],
        "projects":[{"id":"p1","name":"Fixture","objective":"Objective","entries":[],"history":[]}],
        "explicit_notes":{"active":[{"id":"n1","key":"fixture","value":"Note","timestamp":2}],
        "trash":[{"id":"n2","key":"old","value":"Old","timestamp":3}],"deleted":["n3"]},
        "extras":{"v":1,"usage":{"2026-04-05":{"calls":1,"input":2,"cached":3,"output":4}},"events":[],"decisions":{},
        "settings":[],
        "learning":{"v":1,"days":{"2025-01-02":{"parts":{"NIGHT":1},"tools":{"dial":{"worked":1,"failed":0,
        "declined":2}}}},"rulings":{}}}}""")

    /** Every record as text under a stable order, so two memories are compared record by record. */
    private fun canonical(value: Any): String = when (value) {
        is JSONObject -> value.keys().asSequence().sorted()
            .joinToString(",", "{", "}") { JSONObject.quote(it) + ":" + canonical(value.get(it)) }
        is JSONArray -> (0 until value.length()).map { canonical(value.get(it)) }.sorted().joinToString(",", "[", "]")
        is String -> JSONObject.quote(value)
        else -> value.toString()
    }

    private suspend fun memory(): String {
        val file = shared("recovery-probe.eagle")
        MemoryBackup.exportTransfer(context, Uri.fromFile(file), "probe passphrase".toCharArray())
        val root = JSONObject(MemoryBackup.openBytes(file.readBytes(), "probe passphrase".toCharArray()))
        file.delete()
        return canonical(root.apply { remove("exported") })
    }

    private fun opens(secret: String, file: File) =
        runCatching { BackupEnvelope.open(secret.toCharArray(), file.readBytes()).credential }.getOrNull()

    private fun phoneCopy() = checkNotNull(BackupLedger(context).phone.newest())

    private fun registeredOnce() {
        BackupWorker.schedule(context)
        BackupWorker.schedule(context)
        assertEquals(1, WorkManager.getInstance(context).getWorkInfosForUniqueWork(BackupWorker.WORK).get()
            .count { !it.state.isFinished })
    }

    private suspend fun enroll() {
        val salt = MemoryCrypto.newSalt()
        val seed = shared("recovery-seed.eagle")
        seed.writeBytes(MemoryBackup.seal(MemoryCrypto.passphraseKey("seed passphrase".toCharArray(), salt), salt,
            fixture().toString()))
        val restored = MemoryBackup.restore(context, Uri.fromFile(seed), "seed passphrase".toCharArray())
        assertTrue(restored.contains("verified"))
        val before = memory()
        assertTrue(MemoryBackup.setPassphrase(context, forgotten.toCharArray()))
        val key = checkNotNull(RecoveryKeyring.of(context).state()).key.encoded
        val one = RecoveryActions.newCode(context, Credential.CODE_ONE)
        val two = RecoveryActions.newCode(context, Credential.CODE_TWO)
        assertEquals(Credential.CODE_ONE, MemoryBackup.checkCredential(context, one.toCharArray()))
        assertEquals(Credential.CODE_TWO, MemoryBackup.checkCredential(context, two.lowercase().toCharArray()))
        assertTrue(runCatching { MemoryBackup.checkCredential(context, "not his".toCharArray()) }.isFailure)
        val old = shared("recovery-old.eagle").also { phoneCopy().copyTo(it, overwrite = true) }
        // He forgets the backup passphrase: a new one is set without it, and no record changes.
        assertTrue(MemoryBackup.setPassphrase(context, "a new passphrase".toCharArray()))
        MemoryBackup.autoBackup(context, everywhere = true)
        assertEquals(before, memory())
        // Whoever knew the forgotten passphrase opens nothing written from now on.
        assertFalse(key.contentEquals(checkNotNull(RecoveryKeyring.of(context).state()).key.encoded))
        assertNull(opens(forgotten, phoneCopy()))
        assertEquals(Credential.PASSPHRASE, opens("a new passphrase", phoneCopy()))
        assertEquals(Credential.CODE_ONE, opens(one, old))
        assertTrue(BackupLedger(context).status(BackupTarget.PHONE).okAt > 0)
        // The timed backup is really registered with Android.
        registeredOnce()
        // The offline package, written through Android's resolver and read back.
        assertTrue(MemoryBackup.saveOffline(context, Uri.fromFile(copy)))
        shared("recovery-code-1").writeText(one)
        shared("recovery-code-2").writeText(two)
        expected.writeText(before)
    }

    /** A new installation: no key, no passphrase, no primary copy; only the offline file and the second code. */
    private suspend fun restoreElsewhere() {
        assertNull(RecoveryKeyring.of(context).state())
        val empty = memory()
        assertFalse(empty == expected.readText())
        val damaged = shared("recovery-damaged.eagle")
        val good = copy.readBytes()
        val flipped = good.clone().apply { this[size - 5] = (this[size - 5].toInt() xor 1).toByte() }
        listOf(good.copyOf(good.size / 2), flipped)
            .forEach { bad ->
                damaged.writeBytes(bad)
                assertTrue(runCatching {
                    MemoryBackup.restore(context, Uri.fromFile(damaged), code(2).toCharArray())
                }.isFailure)
            }
        listOf(forgotten, "a guess at it", org.ecangi.agent.iaaa.deepmemory.RecoveryCode.create()).forEach {
            assertTrue(runCatching { MemoryBackup.restore(context, Uri.fromFile(copy), it.toCharArray()) }.isFailure)
        }
        assertFalse(MemoryBackup.restorePending(context))
        assertEquals("refused attempts change nothing", empty, memory())
        // The process dies in the middle: the same file finishes it, and nothing is lost or doubled.
        MemoryBackup.afterStage = { if (it == "conversations") error("interrupted") }
        assertTrue(runCatching { MemoryBackup.restore(context, Uri.fromFile(copy), code(2).toCharArray()) }.isFailure)
        MemoryBackup.afterStage = null
        assertTrue(MemoryBackup.restorePending(context))
        assertFalse("no backup of a half restored memory", MemoryBackup.autoBackup(context, everywhere = true))
        assertTrue(MemoryBackup.restore(context, Uri.fromFile(copy), code(2).toCharArray()).contains("verified"))
        assertEquals(expected.readText(), memory())
        assertEquals(Credential.entries.toSet(), RecoveryKeyring.of(context).state()?.credentials)
        MemoryBackup.autoBackup(context, everywhere = true)
        assertEquals(Credential.CODE_ONE, opens(code(1), phoneCopy()))
    }

    private suspend fun manyAtOnce() = coroutineScope {
        val store = DeepMemory.facts(context)
        val before = store.count()
        val writers = List(16) { w ->
            async(Dispatchers.IO) {
                repeat(5) { n ->
                    MemoryBackup.changeMemory(context, Unit) {
                        checkNotNull(store.add("Concurrent record $w-$n", FactStore.Kind.FACT))
                        Unit
                    }
                }
            }
        }
        val backups = async(Dispatchers.IO) { repeat(3) { MemoryBackup.autoBackup(context) } }
        (writers + backups).awaitAll()
        assertEquals(before + 80, store.count())
        expected.writeText(memory())
        MemoryBackup.autoBackup(context, everywhere = true)
        Unit
    }

    private val manifest get() = shared("recovery-manifest.json")
    private fun digest(f: File) = java.security.MessageDigest.getInstance("SHA-256").digest(f.readBytes())
        .joinToString("") { "%02x".format(it) }

    /** Name and content of every file this phone's key sealed, and of the databases it opens. */
    private fun sealedNow(): Map<String, String> {
        val databases = checkNotNull(context.getDatabasePath("eagle_vault.db").parentFile)
        fun head(f: File) = f.inputStream().use { s -> ByteArray(6).also { s.read(it) } }
        fun under(root: File, name: String, extra: (File) -> Boolean) = root.walkTopDown()
            .onEnter { !it.name.startsWith("lost-key-") && it.name != "memory-backups" }
            .filter { it.isFile && !it.name.endsWith("-shm") && (MemoryCrypto.isSealed(head(it)) || extra(it)) }
            .associate { "$name/${it.relativeTo(root).path}" to digest(it) }
        return under(context.filesDir, "files") { it.name == "eagle_vault_state.json" } +
            under(context.noBackupFilesDir, "no-backup") { it.name.startsWith("eagle_facts.db") || it.name == "facts-rows.created" } +
            under(databases, "databases") { it.name.startsWith("eagle_vault.db") }
    }

    private fun copies() = File(context.filesDir, "memory-backups").listFiles().orEmpty()
        .filter { it.name.endsWith(".eagle") }.associate { "copies/${it.name}" to digest(it) }

    /** The app really dies here: no exception, no cleanup, no finally. */
    private fun die(at: String) {
        shared("recovery-died").writeText(at)
        android.os.Process.killProcess(android.os.Process.myPid())
        while (true) Thread.sleep(1_000)
    }

    private suspend fun dieWhilePreparing(point: String) {
        assertNull(DeviceKey.get())
        assertTrue(DeviceKey.lost)
        shared("recovery-died").delete()
        val before = sealedNow() + copies()
        assertTrue("$before", before.keys.any { it.startsWith("databases/") })
        assertTrue("$before", before.keys.any { it.startsWith("no-backup/") })
        assertTrue("$before", before.keys.any { it.startsWith("copies/") })
        manifest.writeText(JSONObject(before).toString())
        LostKeyRecovery.at = { if (it == point) die(it) }
        RecoveryActions.prepareAfterLoss(context, null, code(1).toCharArray())
        fail("$point was never reached")
    }

    /** The next start of the app, before anything else is done. */
    private suspend fun afterDeath() {
        assertTrue(shared("recovery-died").isFile)
        assertFalse("the app started with a new key", DeviceKey.lost)
        val expected = JSONObject(manifest.readText()).let { o -> o.keys().asSequence().associateWith(o::getString) }
        val folder = context.filesDir.listFiles().orEmpty().filter { it.name.startsWith("lost-key-") }
            .maxBy { it.name.removePrefix("lost-key-").toLong() }
        val kept = folder.walkTopDown().filter { it.isFile && !it.name.endsWith("-shm") }
            .associate { it.relativeTo(folder).path to digest(it) }
        assertEquals("every sealed file is kept, whole and in one folder",
            expected.filterKeys { !it.startsWith("copies/") }, kept)
        assertEquals("no copy was touched", expected.filterKeys { it.startsWith("copies/") }, copies())
        awaiting()
    }

    /** Nothing may look recovered or protected yet, and nothing may be written over the copies. */
    private suspend fun awaiting() {
        val before = copies()
        assertTrue(LostKeyRecovery.unfinished(context))
        assertFalse(MemoryBackup.autoBackup(context, everywhere = true))
        val view = RecoveryActions.view(context)
        assertEquals(BackupProblem.RESTORE_PENDING, view.problem)
        assertTrue(Missing.BACKUP_WORKS in view.missing)
        assertEquals(before, copies())
    }

    private suspend fun dieWhileRestoring(stage: String) {
        awaiting()
        shared("recovery-died").delete()
        MemoryBackup.afterStage = { if (it == stage) die(it) }
        RecoveryActions.restoreFromPhone(context, code(1).toCharArray())
        fail("$stage was never reached")
    }

    /** The same copy finishes it; every record is as before, and automatic copies go on by themselves. */
    private suspend fun recovered() {
        assertTrue(shared("recovery-died").isFile)
        awaiting()
        assertTrue(RecoveryActions.restoreFromPhone(context, code(1).toCharArray()).contains("verified"))
        assertEquals(expected.readText(), memory())
        assertFalse(LostKeyRecovery.unfinished(context) || MemoryBackup.restorePending(context))
        assertEquals(Credential.entries.toSet(), RecoveryKeyring.of(context).state()?.credentials)
        val before = copies()
        MemoryBackup.autoBackup(context, everywhere = true)
        assertFalse("a new copy was written", before == copies())
        assertNull(BackupLedger(context).problem)
        assertEquals(Credential.CODE_TWO, opens(code(2), phoneCopy()))
        assertTrue("a copy inside Eagle alone is not protection",
            Missing.SECOND_COPY in RecoveryActions.view(context).missing)
    }

    @Test fun recoveryPhase() = runBlocking<Unit> {
        val phase = InstrumentationRegistry.getArguments().getString("recoveryPhase")
        val point = InstrumentationRegistry.getArguments().getString("recoveryPoint").orEmpty()
        DeviceKey.init(context)
        when (phase) {
            null -> registeredOnce()   // the ordinary suite; test-memory-transfer.sh supplies the other phases
            "enroll" -> enroll()
            "restore" -> restoreElsewhere()
            "concurrent" -> manyAtOnce()
            "same" -> assertEquals(expected.readText(), memory())
            "backup-kill" -> {
                shared("recovery-kill.ready").writeText(android.os.Process.myPid().toString())
                while (true) MemoryBackup.autoBackup(context, everywhere = true)
            }
            "backup-after-kill" -> {
                assertEquals(expected.readText(), memory())
                assertEquals(Credential.CODE_ONE, opens(code(1), phoneCopy()))
            }
            "lose-key" -> java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                .deleteEntry("eagle_memory_v1")
            "prepare" -> {
                assertNull(DeviceKey.get())
                assertTrue(DeviceKey.lost)
                val files = context.filesDir.walk().filter { it.isFile }.associate { it.path to it.length() }
                assertTrue(runCatching {
                    RecoveryActions.prepareAfterLoss(context, null, "not his".toCharArray())
                }.isFailure)
                assertEquals(files, context.filesDir.walk().filter { it.isFile }.associate { it.path to it.length() })
                RecoveryActions.prepareAfterLoss(context, null, code(1).toCharArray())
                assertTrue(context.filesDir.listFiles().orEmpty().any { it.name.startsWith("lost-key-") })
            }
            "die-preparing" -> dieWhilePreparing(point)
            "after-death" -> afterDeath()
            "die-restoring" -> dieWhileRestoring(point.replace('_', ' '))
            "recovered" -> recovered()
            "restore-from-phone" -> {
                assertFalse(DeviceKey.lost)
                assertTrue(RecoveryActions.restoreFromPhone(context, code(1).toCharArray()).contains("verified"))
                assertEquals(expected.readText(), memory())
            }
            else -> fail("Unknown recovery phase")
        }
    }
}
