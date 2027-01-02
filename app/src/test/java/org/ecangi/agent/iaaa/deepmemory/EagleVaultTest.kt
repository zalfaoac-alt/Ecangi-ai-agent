package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.SourceLedger
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.UsageLedger
import org.ecangi.agent.iaaa.selfimprove.FailureLog
import org.ecangi.agent.iaaa.selfimprove.ImprovementProposals
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDate

/** In-memory stand-in with the same contract as SqliteVault (the real database is tested on the emulator). */
class InMemoryVault(override val root: File) : EagleVault {
    val docs = linkedMapOf<String, EagleVault.Row>()
    val aside = mutableListOf<Pair<String, Long>>()
    var failNextStoreAll = false
    override fun load(name: String) = docs[name]
    override fun store(name: String, body: ByteArray) = storeAll(mapOf(name to body))
    override fun storeAll(rows: Map<String, ByteArray>) {
        if (failNextStoreAll) { failNextStoreAll = false; error("simulated database failure") }
        rows.forEach { (n, b) -> docs[n] = EagleVault.Row(b, docs[n]?.body) }
    }
    val keptDamaged = mutableListOf<Pair<String, ByteArray>>()
    override fun replaceDamaged(name: String, body: ByteArray, lastGood: ByteArray) {
        docs[name]?.let { keptDamaged += name to it.body }
        docs[name] = EagleVault.Row(body, lastGood)
    }
    override fun storeWhen(name: String, body: ByteArray, lastGood: ByteArray?, gate: CommitGate) = gate.commit {
        if (lastGood == null) store(name, body) else replaceDamaged(name, body, lastGood)
    }
    val asideKept = mutableListOf<EagleVault.Aside>()
    private val asideBodies = HashMap<Long, ByteArray>()
    override fun setAside(name: String, reason: String) {
        val row = docs.remove(name) ?: return
        val now = SecureJson.lossTime()
        aside += name to now
        val id = (asideKept.maxOfOrNull { it.id } ?: 0) + 1
        asideKept += EagleVault.Aside(id, name, now, reason); asideBodies[id] = row.body
    }
    override fun asideRows() = asideKept.sortedByDescending { it.at }
    override fun asideBody(id: Long) = asideBodies[id]
    override fun dropAside(id: Long) { asideKept.removeAll { it.id == id }; asideBodies.remove(id) }
    override fun lastAsideAt(name: String) = aside.filter { it.first == name }.maxOfOrNull { it.second }
    override fun names() = docs.keys.toSet()
    override fun remove(name: String) { docs.remove(name) }
}

/** Memory unification step 3: routed stores live in the vault, sealed; other files are untouched. Synthetic data, test
 * key. */
class EagleVaultTest {
    private val key = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private lateinit var root: File
    private lateinit var vault: InMemoryVault

    @Before fun setUp() {
        DeviceKey.override = { key }
        root = Files.createTempDirectory("vault").toFile()
        vault = InMemoryVault(root); SecureJson.vault = vault
    }

    @After fun tearDown() { SecureJson.vault = null; SecureJson.unavailableRoot = null;
        SecureJson.vaultAuthority = false; SecureJson.unresolved = emptySet(); SecureJson.vaultForeign = false;
        SecureJson.vaultDamaged = false; SecureJson.acknowledgedAt = 0; SecureJson.setAside = null;
        SecureJson.recovered = null; DeviceKey.override = null; root.deleteRecursively() }

    @Test fun routingCoversOnlyTheListedMemoryFilesUnderTheAppDirectory() {
        assertEquals("deepmemory/facts.json", VaultRouting.nameOf(root, File(root, "deepmemory/facts.json")))
        assertEquals("usage.json", VaultRouting.nameOf(root, File(root, "./usage.json")))
        assertNull(VaultRouting.nameOf(root, File(root, "execution/tasks.json")))
        assertNull(VaultRouting.nameOf(root, File(root, "schedules.json")))
        assertNull(VaultRouting.nameOf(root, File(root.parentFile, "usage.json")))
        assertNull(VaultRouting.nameOf(root, File(root, "../" + root.name + "x/usage.json")))
    }

    @Test fun everyRoutedStoreWritesSealedRecordsToTheVaultAndNoFile() {
        val facts = File(root, "deepmemory/facts.json")
        SecureJson.write(facts, """{"facts":[1]}""")
        MemoryStore(File(root, "sovereign_memory.json")).save(listOf(SovereignMemory.Entry("1", "name", "Rita", 5)))
        UsageLedger(File(root, "usage.json")).add(LocalDate.parse("2026-12-01"), UsageLedger.Day(1, 2, 3, 4))
        ImprovementProposals.Decisions(File(root, "improvement_decisions.json")).set("p",
            ImprovementProposals.Status.APPROVED)
        FailureLog(File(root, "improvement_log.json")).record(FailureLog.Kind.TOOL_FAILURE, "k", "example")
        SourceLedger(root).mergeFrom(listOf(SourceLedger.Entry("s", "https://x.example", 1, 200, "d".repeat(64), 3)))

        assertEquals(setOf("deepmemory/facts.json", "sovereign_memory.json", "usage.json", "improvement_decisions.json",
            "improvement_log.json", "source_ledger.json"), vault.names())
        vault.docs.values.forEach { assertTrue("vault rows are sealed", MemoryCrypto.isSealed(it.body)) }
        val files = root.walkTopDown().filter { it.isFile }.map { it.name }.toList()
        assertEquals("nothing written beside the vault", emptyList<String>(), files)

        assertEquals("Rita", MemoryStore(File(root, "sovereign_memory.json")).load().single().value)
        assertEquals(UsageLedger.Day(1, 2, 3, 4), UsageLedger(File(root, "usage.json")).day(
            LocalDate.parse("2026-12-01")))
        assertEquals(ImprovementProposals.Status.APPROVED,
            ImprovementProposals.Decisions(File(root, "improvement_decisions.json")).all()["p"])
        assertEquals("example", FailureLog(File(root, "improvement_log.json")).all().single().example)
        assertEquals("https://x.example", SourceLedger(root).list().single().url)
        assertEquals("""{"facts":[1]}""", SecureJson.text(facts))
    }

    @Test fun anUnroutedFileStaysAFile() {
        val tasks = File(root, "execution/tasks.json")
        SecureJson.write(tasks, "[]")
        assertTrue(tasks.isFile); assertTrue(vault.names().isEmpty())
    }

    @Test fun withoutTheKeyARecordIsNeitherReadAsEmptyNorOverwritten() {
        val notes = File(root, "sovereign_memory.json")
        MemoryStore(notes).save(listOf(SovereignMemory.Entry("1", "k", "kept", 1)))
        val before = vault.load("sovereign_memory.json")!!.body
        DeviceKey.override = { null }
        assertTrue(runCatching { MemoryStore(notes).load() }.exceptionOrNull() is SecureJson.Damaged)
        assertTrue(runCatching { SecureJson.write(notes, "[]") }.exceptionOrNull() is SecureJson.Damaged)
        assertArrayEquals(before, vault.load("sovereign_memory.json")!!.body)
        DeviceKey.override = { key }
        assertEquals("kept", MemoryStore(notes).load().single().value)
    }

    @Test fun aDamagedRecordFallsBackToThePreviousVersionThenIsSetAsideNeverDeleted() {
        val facts = File(root, "deepmemory/facts.json")
        SecureJson.write(facts, """{"v":1}"""); SecureJson.write(facts, """{"v":2}""")
        val good = vault.docs["deepmemory/facts.json"]!!
        vault.docs["deepmemory/facts.json"] = EagleVault.Row(MemoryCrypto.seal(key, "{broken".toByteArray()), good.prev)
        var seen: String? = null
        SecureJson.read(facts) { seen = JSONObject(it).toString() }
        assertEquals("""{"v":1}""", seen)

        vault.docs["deepmemory/facts.json"] = EagleVault.Row(byteArrayOf(9, 9, 9, 9, 9, 9), null)
        // Phase 1: the read that finds the damage reports it, and the next reads too, until the owner decides.
        assertTrue(runCatching { SecureJson.read(facts) { JSONObject(it) } }.exceptionOrNull() is SecureJson.Damaged)
        assertNull(vault.load("deepmemory/facts.json")); assertNotNull(vault.lastAsideAt("deepmemory/facts.json"))
        assertTrue("never answered as empty", runCatching {
            SecureJson.read(facts) { } }.exceptionOrNull() is SecureJson.Damaged)
        assertTrue(runCatching { MemoryStore(File(root, "sovereign_memory.json")).loadTrash() }.isSuccess)
    }

    @Test fun anExplicitNoteRecordSetAsideIsNeverAnEmptyAuthority() {
        val notes = File(root, "sovereign_memory.json")
        MemoryStore(notes).save(listOf(SovereignMemory.Entry("1", "k", "v", 1)))
        vault.setAside("sovereign_memory.json", "test")
        assertTrue(runCatching { MemoryStore(notes).loadActiveForBackup() }.exceptionOrNull() is SecureJson.Damaged)
    }

    @Test fun theUsageLedgerNeverThrowsToTheScreenWithoutTheKeyAndNeverCountsOverTheRecord() {
        val usage = File(root, "usage.json"); val ledger = UsageLedger(usage); val day = LocalDate.parse("2026-12-03")
        ledger.add(day, UsageLedger.Day(5, 5, 5, 5))
        val before = vault.load("usage.json")!!.body
        DeviceKey.override = { null }
        assertNull("no crash, no count", ledger.day(day))
        // No invented counts, but unreadable storage is now explicitly incomplete, not a measured zero.
        assertEquals(UsageLedger.Day(0, 0, 0, 0, partial = true), ledger.month(day))
        assertFalse(ledger.measuredDay(day).complete)
        // refused
        assertTrue(runCatching { ledger.add(day, UsageLedger.Day(1, 1, 1, 1)) }.exceptionOrNull() is SecureJson.Damaged)
        assertArrayEquals(before, vault.load("usage.json")!!.body)
        DeviceKey.override = { key }
        assertEquals(UsageLedger.Day(5, 5, 5, 5), ledger.day(day))
        assertEquals(UsageLedger.Day(5, 5, 5, 5), ledger.month(day))
    }

    @Test fun theBackupNeverExportsAnUnreadableRecordAsEmpty() {
        val stores = BackupExtras.Stores.of(root, object : BackupExtras.SettingsAccess {
            override fun read(store: String, key: String): Any? = null
            override fun writeIfAbsent(store: String, key: String, value: Any) = false
        })
        stores.usage.add(LocalDate.parse("2026-12-01"), UsageLedger.Day(1, 1, 1, 1))
        stores.decisions.set("p", ImprovementProposals.Status.LATER)
        assertEquals(1, BackupExtras.export(stores).getJSONObject("usage").length())
        DeviceKey.override = { null }
        assertTrue("usage: throws, not an empty export",
            runCatching { stores.usage.exportDays() }.exceptionOrNull() is SecureJson.Damaged)
        assertTrue("decisions: throws, not an empty export",
            runCatching { stores.decisions.strict() }.exceptionOrNull() is SecureJson.Damaged)
        assertTrue(runCatching { BackupExtras.export(stores) }.isFailure)
        assertTrue("the screens still read safely", stores.decisions.all().isEmpty() &&
            stores.usage.day(LocalDate.parse("2026-12-01")) == null)
    }

    @Test fun aWriteRetiresTheOldFilesInsteadOfDeletingThem() {
        val usage = File(root, "usage.json").apply { writeText("""{"2026-11-01":{"calls":1,"input":1,"cached":0,"output":1}}""") }
        val ledger = UsageLedger(usage)
        assertEquals(1L, ledger.day(LocalDate.parse("2026-11-01"))!!.calls)   // read from the old file until migrated
        ledger.add(LocalDate.parse("2026-11-02"), UsageLedger.Day(1, 1, 0, 1))
        assertFalse(usage.exists())
        assertEquals(1, root.listFiles()!!.count { it.name.startsWith("usage.json.migrated-") })
        assertEquals(1L, UsageLedger(usage).day(LocalDate.parse("2026-11-01"))!!.calls)
    }

    /** Owner's phone, Dec 11 2026: a stored file over 2 MB could not be read back («Row too big to fit into
     * CursorWindow»). */
    @Test fun largeRecordsAreReadInSlicesThatCoverEveryByteOnce() {
        assertEquals(emptyList<Pair<Long, Int>>(), EagleVault.slices(0))
        assertEquals(listOf(1L to 10), EagleVault.slices(10))
        val big = 5L * 1024 * 1024 + 3
        val s = EagleVault.slices(big)
        assertEquals(big, s.sumOf { it.second.toLong() })
        assertEquals(1L, s.first().first)
        s.zipWithNext().forEach { (a, b) -> assertEquals(a.first + a.second, b.first) }
        assertTrue(s.all { it.second <= EagleVault.SLICE })
    }

    /**
     * Android 8 wraps the damage it meets while opening; without this his memory stayed closed with no way to recover
     * it.
     */
    @Test fun damageIsKnownAlsoInsideAnotherError() {
        val damage = android.database.sqlite.SQLiteDatabaseCorruptException("malformed")
        assertTrue(SqliteVault.corrupt(damage))
        assertTrue(SqliteVault.corrupt(IllegalStateException("Failed to change locale", RuntimeException(damage))))
        assertFalse(SqliteVault.corrupt(IllegalStateException("disk full", java.io.IOException())))
    }
}
