package org.ecangi.agent.iaaa.deepmemory

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.SourceLedger
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.UsageLedger
import org.ecangi.agent.iaaa.projects.ProjectStore
import org.ecangi.agent.iaaa.selfimprove.FailureLog
import org.ecangi.agent.iaaa.selfimprove.ImprovementProposals
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** C2: restore journal, verification, omissions, concurrency and kept records. Synthetic data, test key. */
class C2RestoreTest {
    private val key = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private lateinit var root: File
    private lateinit var vault: InMemoryVault

    private class MapSettings(val map: MutableMap<String, Any> = mutableMapOf()) : BackupExtras.SettingsAccess {
        override fun read(store: String, key: String) = map["$store/$key"]
        override fun writeIfAbsent(store: String, key: String, value: Any): Boolean =
            if (map.containsKey("$store/$key")) false else { map["$store/$key"] = value; true }
    }

    @Before fun setUp() {
        DeviceKey.override = { key }
        root = Files.createTempDirectory("c2").toFile()
        vault = InMemoryVault(root)
        assertEquals(VaultInstaller.Health.OK, VaultInstaller.installWith(root) { VaultInstaller.Opened(vault, false) })
    }

    @After fun tearDown() {
        SecureJson.vault = null; SecureJson.unavailableRoot = null; SecureJson.vaultDamaged = false;
            SecureJson.acknowledgedAt = 0
        SecureJson.vaultAuthority = false; SecureJson.unresolved = emptySet(); SecureJson.vaultForeign = false
        SecureJson.restoring = false; SecureJson.restoreWriter.remove(); SecureJson.setAside = null
        DeviceKey.override = null; root.deleteRecursively()
    }

    private fun f(name: String) = File(root, name)
    private fun damaged(block: () -> Any?) = runCatching(block).exceptionOrNull() is SecureJson.Damaged

    private val backupJson = """{"format":"eagle-memory","version":2,"exported":1,
        "facts":[{"id":"f1","text":"works from a phone","kind":"FACT","source":"chat","created":1,"updated":1}],
        "summaries":{"s1":{"covered":4,"text":"summary"}},
        "sessions":[{"id":"s1","title":"t","messages":[{"role":"user","content":"hi","timestamp":5}],"updatedAt":5}],
        "projects":[],
        "explicit_notes":{"active":[{"id":"n1","key":"city","value":"Beirut","timestamp":1}],"trash":[]},
        "extras":{"v":1,"usage":{"2026-12-01":{"calls":2,"input":0,"cached":0,"output":0}},"sources":[],"events":[],
          "decisions":{"p1":"LATER"},"settings":[{"store":"eagle_approved_avatar_ui","key":"selected","value":"LEO"}],"sources_unreadable":true}}"""

    private fun extras(settings: MapSettings) = BackupExtras.Stores.of(root, settings)

    @Test fun verificationFindsEveryMissingSectionAndPassesOnlyWhenAllIsHere() {
        val input = MemoryRestoreInput.parse(backupJson)
        val facts = FactStore(f("deepmemory/facts.json"))
        val settings = MapSettings()
        fun actual(sessions: List<org.ecangi.agent.cleanv2.ChatSession>, notes: SovereignMemory.Snapshot,
            summaries: JSONObject) =
            MemoryRestoreVerification.Actual(facts, summaries, sessions, emptyList(), notes, extras(settings))
        val before = MemoryRestoreVerification.missing(input,
            actual(emptyList(), SovereignMemory.Snapshot(emptyList(), emptyList()), JSONObject()))
        listOf("facts", "summaries", "conversations", "explicit notes", "usage days", "decisions",
            "settings").forEach { s ->
            assertTrue("$s reported missing: $before", before.any { it.startsWith(s) })
        }
        // The stores' own merges place everything (as the restore stages do).
        facts.mergeFrom(input.facts)
        BackupExtras.restore(extras(settings), input.extras!!)
        // covers more: kept
        val summaries = JSONObject().put("s1", JSONObject().put("covered", 9).put("text", "longer here"))
        assertEquals(emptyList<String>(), MemoryRestoreVerification.missing(input,
            actual(input.sessions, input.explicit!!, summaries)))
        // A message dropped from a conversation is found missing.
        val cut = input.sessions.map { it.copy(messages = emptyList()) }
        assertEquals(listOf("conversations (1)"), MemoryRestoreVerification.missing(input,
            actual(cut, input.explicit!!, summaries)))
        assertEquals(listOf("sources (unreadable when this backup was made)"),
            MemoryRestoreVerification.notInBackup(input))
    }

    @Test fun aBackupWithoutNotesOrLedgersSaysSoInsteadOfClaimingThem() {
        val v1 = MemoryRestoreInput.parse("""{"format":"eagle-memory","version":1,"exported":1,"facts":[],"summaries":{},"sessions":[]}""")
        assertEquals(listOf("explicit notes", "usage, sources, improvement records and settings"),
            MemoryRestoreVerification.notInBackup(v1))
    }

    @Test fun anOlderCheckpointResumesWithLedgersAsTheLastStage() {
        val marker = File(root, "progress")
        val bytes = "backup bytes".toByteArray()
        val applied = mutableListOf<Int>()
        // An earlier version stopped after its 4 stages (ledgers were not a stage then).
        assertTrue(runCatching { MemoryRestoreJournal(marker, 4).apply(bytes,
            listOf({ applied += 0 }, { applied += 1 }, { applied += 2 }, { error("stop") })) }.isFailure)
        val fp = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals("EAGLE-RESTORE-1 $fp 3", marker.readText())
        applied.clear()
        assertTrue(MemoryRestoreJournal(marker, 5).apply(bytes, (0..4).map { i -> { applied += i } }))
        assertEquals("only the rest runs, ledgers last", listOf(3, 4), applied)
        // Six stages (notes and ledgers) also checkpoint and resume.
        applied.clear()
        assertTrue(runCatching { MemoryRestoreJournal(marker, 6).apply(bytes,
            (0..5).map { i -> { if (i == 5) error("stop") else applied += i } }) }.isFailure)
        assertEquals(5, MemoryRestoreJournal(marker, 6).nextStage(bytes))
        assertTrue(runCatching { MemoryRestoreJournal(marker,
            6).nextStage("another file".toByteArray()) }.exceptionOrNull() is SecureJson.Damaged)
    }

    @Test fun nothingElseWritesDuringARestoreButTheRestoreItself() {
        val inside = CountDownLatch(1); val done = CountDownLatch(1)
        var other: Throwable? = null
        val writer = Thread {
            inside.await(5, TimeUnit.SECONDS)
            other = runCatching { SecureJson.write(f("projects.json"), "[]") }.exceptionOrNull()
            done.countDown()
        }
        writer.start()
        VaultInstaller.underOwnerRestore(decides = false) {
            inside.countDown(); assertTrue(done.await(5, TimeUnit.SECONDS))
            SecureJson.write(f("deepmemory/summaries.json"), "{}")            // the restore itself writes
        }
        assertTrue("another writer is refused during the restore: $other", other is SecureJson.Damaged)
        assertTrue(vault.load("deepmemory/summaries.json") != null)
        assertTrue(vault.load("projects.json") == null)
        SecureJson.write(f("projects.json"), "[]")                            // after it, writes go on
        // A restore coroutine keeps its right on any thread it resumes on.
        SecureJson.restoring = true
        try {
            runBlocking { withContext(Dispatchers.IO + SecureJson.restoreWriter.asContextElement(true)) {
                SecureJson.write(f("usage.json"), "{}") } }
            assertTrue(damaged { SecureJson.write(f("usage.json"), "{}") })
        } finally { SecureJson.restoring = false }
    }

    @Test fun keptRecordsAreListedImportableAsBackupsAndDeletedOnlyOnRequest() {
        SecureJson.write(f("projects.json"), JSONArray().put(
            ProjectStore.encode(ProjectStore(f("x.json")).create("Eagle", "agent"))).toString())
        vault.setAside("projects.json", "damaged")
        f("usage.json.conflict-5").writeText("""{"2026-12-01":{"calls":3,"input":0,"cached":0,"output":0}}""")
        f("source_ledger.json.unreadable-6").writeText("garbage")
        f("unrelated.txt.conflict-7").writeText("x")
        val items = VaultQuarantine.list()
        assertEquals(setOf("projects.json", "usage.json", "source_ledger.json"), items.map { it.name }.toSet())
        // Each kept record becomes a backup holding only its section, validated like any backup.
        val project = items.first { it.name == "projects.json" }
        assertEquals(1, MemoryRestoreInput.parse(VaultQuarantine.asBackup(project,
            VaultQuarantine.text(project))).projects.length())
        val usage = items.first { it.name == "usage.json" }
        assertEquals(3L, MemoryRestoreInput.parse(VaultQuarantine.asBackup(usage,
            VaultQuarantine.text(usage))).extras!!.usage.values.single().calls)
        val bad = items.first { it.name == "source_ledger.json" }
        assertTrue("a damaged copy can only be deleted", damaged { VaultQuarantine.text(bad) })
        // Every section kind converts.
        listOf("deepmemory/facts.json" to """{"version":2,"facts":[]}""", "deepmemory/summaries.json" to "{}", "chat_sessions.json" to "[]",
            "sovereign_memory.json" to "[]", "sovereign_memory_trash.json" to "[]", "source_ledger.json" to "[]",
            "improvement_log.json" to """{"v":1,"events":[]}""", "improvement_decisions.json" to """{"v":1,"decisions":{}}""").forEach { (n, t) ->
            MemoryRestoreInput.parse(VaultQuarantine.asBackup(
                VaultQuarantine.Item.File(f("$n.conflict-1"), n, 1, "test"), t))
        }
        // Deleting is refused during a restore, and otherwise removes exactly the chosen copy.
        SecureJson.restoring = true
        try { assertTrue(damaged { VaultQuarantine.delete(usage) }) } finally { SecureJson.restoring = false }
        VaultQuarantine.delete(usage); VaultQuarantine.delete(project)
        assertFalse(f("usage.json.conflict-5").exists())
        assertEquals(setOf("source_ledger.json"), VaultQuarantine.list().map { it.name }.toSet())
        assertTrue(f("unrelated.txt.conflict-7").exists())
    }

    @Test fun aBackupThatMarksItsSourcesUnreadableIsParsedAsMissingNotEmpty() {
        val p = BackupExtras.parse(JSONObject("""{"v":1,"sources_unreadable":true}"""))!!
        assertTrue(p.sourcesMissing)
        assertFalse(BackupExtras.parse(JSONObject("""{"v":1}"""))!!.sourcesMissing)
        // Untouched stores stay untouched by parsing.
        assertTrue(SourceLedger(root).list().isEmpty());
            assertTrue(UsageLedger(f("usage.json")).day(LocalDate.parse("2026-12-01")) == null)
        assertTrue(FailureLog(f("improvement_log.json")).all().isEmpty());
            assertTrue(ImprovementProposals.Decisions(f("improvement_decisions.json")).all().isEmpty())
    }
}
