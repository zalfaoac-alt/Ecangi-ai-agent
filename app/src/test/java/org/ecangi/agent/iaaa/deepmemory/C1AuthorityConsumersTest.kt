package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.SourceLedger
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.UsageLedger
import org.ecangi.agent.iaaa.projects.ProjectStore
import org.ecangi.agent.iaaa.selfimprove.FailureLog
import org.ecangi.agent.iaaa.selfimprove.ImprovementProposals
import org.junit.After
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

/**
 * C1 (independent auditor): every consumer of the vault, in every lost or unreachable state, either reports the
 * failure or shows nothing while refusing to write; none turns the loss into an empty memory that is then saved over,
 * and none reads an old file once the vault is the authority. Synthetic data, test key.
 */
class C1AuthorityConsumersTest {
    private val key = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private lateinit var root: File
    private lateinit var vault: InMemoryVault
    private val day = LocalDate.parse("2026-12-01")

    @Before fun setUp() {
        DeviceKey.override = { key }
        root = Files.createTempDirectory("c1").toFile()
        vault = InMemoryVault(root)
        // A first start: the vault becomes the authority and records its identity.
        assertEquals(VaultInstaller.Health.OK, VaultInstaller.installWith(root) { VaultInstaller.Opened(vault, false) })
        assertTrue(VaultState.read(root).migrated); assertNotNull(VaultState.read(root).vaultId)
        seed()
    }

    @After fun tearDown() {
        SecureJson.vault = null; SecureJson.unavailableRoot = null; SecureJson.vaultDamaged = false;
            SecureJson.acknowledgedAt = 0
        SecureJson.vaultAuthority = false; SecureJson.unresolved = emptySet(); SecureJson.vaultForeign = false;
            SecureJson.restoring = false; SecureJson.setAside = null; DeviceKey.override = null;
            root.deleteRecursively()
    }

    private fun f(name: String) = File(root, name)
    private fun seed() {
        MemoryStore(f("sovereign_memory.json")).save(listOf(SovereignMemory.Entry("1", "city", "Beirut", 1)))
        FactStore(f("deepmemory/facts.json")).add("works from a phone", FactStore.Kind.FACT)
        SessionSummaries(f("deepmemory/summaries.json")).put("k", 4, "summary text")
        ProjectStore(f("projects.json")).create("Eagle", "agent")
        UsageLedger(f("usage.json")).add(day, UsageLedger.Day(3, 3, 0, 3))
        FailureLog(f("improvement_log.json")).record(FailureLog.Kind.TOOL_FAILURE, "k", "e")
        ImprovementProposals.Decisions(f("improvement_decisions.json")).set("p", ImprovementProposals.Status.LATER)
    }

    private fun damaged(block: () -> Any?) = runCatching(block).exceptionOrNull() is SecureJson.Damaged

    /** What every state must hold: reads report or show nothing, every write is refused, nothing stored changes. */
    private fun assertNothingReadAsEmptyAndNothingSavedOver(what: String) {
        val before = vault.docs.mapValues { it.value.body.toList() }
        assertTrue("$what: notes", damaged { MemoryStore(f("sovereign_memory.json")).load() })
        assertTrue("$what: notes for backup", damaged { MemoryStore(f("sovereign_memory.json")).loadActiveForBackup() })
        assertTrue("$what: notes write", damaged { SecureJson.write(f("sovereign_memory.json"), "[]") })
        val facts = FactStore(f("deepmemory/facts.json"))
        assertTrue("$what: facts shown as none", facts.all().isEmpty())
        assertNull("$what: facts write refused", facts.add("new fact", FactStore.Kind.FACT))
        val summaries = SessionSummaries(f("deepmemory/summaries.json"))
        summaries.put("k2", 4, "x")   // refused quietly by design; proved by the last check below
        assertTrue("$what: summaries marked damaged", summaries.damaged)
        assertTrue("$what: projects", damaged { ProjectStore(f("projects.json")).all() })
        val usage = UsageLedger(f("usage.json"))
        assertNull("$what: usage shows no count", usage.day(day))
        assertFalse("$what: usage day not complete", usage.measuredDay(day).complete)
        assertTrue("$what: usage export", damaged { usage.exportDays() })
        assertTrue("$what: usage write", damaged { usage.add(day, UsageLedger.Day(1, 1, 0, 1)) })
        assertTrue("$what: sources", damaged { SourceLedger(root).list() })
        assertTrue("$what: failure log for backup", damaged { FailureLog(f("improvement_log.json")).strict() })
        // These two writers log quietly by design; that they wrote nothing is proved by the last check below.
        runCatching { FailureLog(f("improvement_log.json")).record(FailureLog.Kind.TOOL_FAILURE, "k2", "e") }
        assertTrue("$what: decisions for backup", damaged {
            ImprovementProposals.Decisions(f("improvement_decisions.json")).strict() })
        runCatching { ImprovementProposals.Decisions(f("improvement_decisions.json")).set("q",
            ImprovementProposals.Status.LATER) }
        assertTrue("$what: restore preflight", damaged { MemoryRestoreDestination.verify(root) })
        assertEquals("$what: nothing stored changed", before, vault.docs.mapValues { it.value.body.toList() })
    }

    @Test fun aDatabaseReplacedAfterDamageIsNeverAnEmptyMemory() {
        val keep = vault.docs.toMap()
        vault.docs.clear()                       // the fresh database after the damaged one was set aside
        SecureJson.vault = null
        assertEquals(VaultInstaller.Health.DAMAGED, VaultInstaller.installWith(root) {
            VaultInstaller.Opened(vault, true) })
        assertNothingReadAsEmptyAndNothingSavedOver("replaced database")
        assertTrue(keep.isNotEmpty())
    }

    @Test fun aDatabaseThatCannotOpenIsNeverReplacedByOldFiles() {
        SecureJson.vault = null
        f("sovereign_memory.json").writeText("""[{"id":"x","key":"stale","value":"old","timestamp":1}]""")
        f("usage.json").writeText("""{"2026-12-01":{"calls":99}}""")
        assertEquals(VaultInstaller.Health.UNAVAILABLE, VaultInstaller.installWith(root) { error("disk") })
        assertTrue(SecureJson.isRouted(f("usage.json")))
        assertTrue(damaged { MemoryStore(f("sovereign_memory.json")).load() })
        assertNull("old usage file not counted", UsageLedger(f("usage.json")).day(day))
        assertTrue(damaged { UsageLedger(f("usage.json")).add(day, UsageLedger.Day(1, 1, 0, 1)) })
        assertTrue(damaged { SourceLedger(root).list() })
        assertTrue(damaged { MemoryRestoreDestination.verify(root) })
        assertTrue("old files untouched", f("usage.json").readText().contains("99"))
    }

    @Test fun everyRecordSetAsideIsReportedUntilTheOwnerDecidesThenIsAnEmptyAuthority() {
        listOf("sovereign_memory.json", "deepmemory/facts.json", "deepmemory/summaries.json", "projects.json",
            "usage.json",
            "improvement_log.json", "improvement_decisions.json").forEach { vault.setAside(it, "test") }
        vault.docs.remove("source_ledger.json"); vault.aside += "source_ledger.json" to System.currentTimeMillis()
        assertNothingReadAsEmptyAndNothingSavedOver("records set aside")
        VaultInstaller.acceptFreshStart(System.currentTimeMillis() + 1)
        assertTrue(MemoryStore(f("sovereign_memory.json")).load().isEmpty())
        assertTrue(MemoryStore(f("sovereign_memory.json")).loadActiveForBackup().isEmpty())
        assertTrue(SourceLedger(root).list().isEmpty())
        MemoryRestoreDestination.verify(root)
        UsageLedger(f("usage.json")).add(day, UsageLedger.Day(1, 1, 0, 1))
        assertEquals(1L, UsageLedger(f("usage.json")).day(day)!!.calls)
    }

    @Test fun anOldFileThatReappearsAfterMigrationIsNeverReadAsMemory() {
        vault.docs.remove("usage.json"); vault.docs.remove("source_ledger.json")   // nothing stored yet for these
        f("usage.json").writeText("""{"2026-12-01":{"calls":99,"input":0,"cached":0,"output":0}}""")
        f("source_ledger.json").writeText("""[{"sourceId":"s","url":"https://x.example","fetchedAt":1,"httpCode":200,"contentHash":"h","contentLength":1}]""")
        f("sovereign_memory_trash.json").writeText("""[{"id":"t","key":"k","value":"stale trash","timestamp":1}]""")
        assertFalse(SecureJson.exists(f("usage.json")))
        assertNull(UsageLedger(f("usage.json")).day(day))
        assertTrue(SourceLedger(root).list().isEmpty())
        assertTrue(MemoryStore(f("sovereign_memory_trash.json")).load().isEmpty())
        MemoryRestoreDestination.verify(root)   // the stray files are not destinations
        // C1-AUD-01: at the next start they are NOT imported (they could bring back deleted memory): kept, sealed, as
        // conflicts for the owner, and the records stay as they were.
        assertEquals(VaultInstaller.Health.OK, restart(vault))
        assertNull(vault.load("usage.json")); assertNull(vault.load("source_ledger.json"));
            assertNull(vault.load("sovereign_memory_trash.json"))
        assertNull(UsageLedger(f("usage.json")).day(day))
        assertTrue(MemoryStore(f("sovereign_memory_trash.json")).load().isEmpty())
        assertFalse(f("usage.json").exists()); assertFalse(f("sovereign_memory_trash.json").exists())
        val kept = root.listFiles()!!.filter { ".conflict-" in it.name }
        assertEquals(3, kept.size)
        kept.forEach { assertFalse("sealed", String(it.readBytes(), Charsets.ISO_8859_1).contains("stale trash")) }
        assertNotNull(SecureJson.setAside)
        // And again at the following start: still nothing imported.
        assertEquals(VaultInstaller.Health.OK, restart(vault)); assertNull(vault.load("usage.json"))
    }

    private fun restart(db: EagleVault, replaced: Boolean = false): VaultInstaller.Health {
        SecureJson.vault = null; SecureJson.vaultDamaged = false; SecureJson.vaultAuthority = false;
            SecureJson.acknowledgedAt = 0
        return VaultInstaller.installWith(root) { VaultInstaller.Opened(db, replaced) }
    }

    /** C1-AUD-02: the database file deleted (SQLite then creates an empty one), or a zero-length file, at a restart. */
    @Test fun aMissingDatabaseAtRestartIsALossNeverANewEmptyMemory() {
        vault = InMemoryVault(root)                         // what SQLite opens after the file disappeared
        assertEquals(VaultInstaller.Health.DAMAGED, restart(vault))
        assertNothingReadAsEmptyAndNothingSavedOver("missing database")
        assertEquals("still reported after another restart", VaultInstaller.Health.DAMAGED, restart(vault))
        assertTrue(damaged { MemoryStore(f("sovereign_memory.json")).load() })
        assertTrue(VaultState.read(root).damaged)
    }

    /** C1-AUD-02: another database, or one replaced half-way (rows present but not this vault's identity). */
    @Test fun aDifferentOrHalfReplacedDatabaseIsALoss() {
        val other = InMemoryVault(root).apply { docs.putAll(vault.docs); docs.remove(VaultRouting.IDENTITY) }
        assertEquals(VaultInstaller.Health.DAMAGED, restart(other))
        val foreign = InMemoryVault(root).apply { docs.putAll(vault.docs);
            store(VaultRouting.IDENTITY, "another".toByteArray()) }
        assertEquals(VaultInstaller.Health.DAMAGED, restart(foreign))
        // The real database comes back: still reported until the owner decides (the damage was recorded).
        assertEquals(VaultInstaller.Health.DAMAGED, restart(vault))
        VaultInstaller.acceptFreshStart()
        assertEquals(VaultInstaller.Health.OK, restart(vault))
        assertEquals("Beirut", MemoryStore(f("sovereign_memory.json")).load().single().value)
    }

    /** Recovery that IS legitimate: the first migration stopped after its commit, before renaming every old file. */
    @Test fun anInterruptedFirstMigrationIsCompletedNotTreatedAsLoss() {
        val fresh = Files.createTempDirectory("c1b").toFile()
        try {
            val db = InMemoryVault(fresh)
            val text = """[{"id":"1","key":"a","value":"same","timestamp":1}]"""
            db.storeAll(mapOf("sovereign_memory.json" to SecureJson.encode(text),
                "usage.json" to SecureJson.encode("{}")))
            File(fresh, "usage.json.migrated-1").writeText("{}")          // renamed before the stop
            File(fresh, "sovereign_memory.json").writeText(text)          // not yet renamed
            SecureJson.vault = null
            assertEquals(VaultInstaller.Health.OK, VaultInstaller.installWith(fresh) {
                VaultInstaller.Opened(db, false) })
            assertFalse(File(fresh, "sovereign_memory.json").exists())
            assertTrue(VaultState.read(fresh).migrated); assertNotNull(db.load(VaultRouting.IDENTITY))
        } finally { fresh.deleteRecursively() }
    }

    /** C1-AUD-03: direct writes and read-modify-write never replace a record that cannot be opened. */
    @Test fun writesOverADamagedRecordAreRefusedAndTheRecordKept() {
        val broken = MemoryCrypto.seal(key, "{broken".toByteArray())
        vault.docs["projects.json"] = EagleVault.Row(broken, null)
        assertTrue(damaged { SecureJson.write(f("projects.json"), "[]") })
        assertNull(vault.load("projects.json")); assertNotNull(vault.lastAsideAt("projects.json"))
        assertTrue("still refused afterwards", damaged { SecureJson.write(f("projects.json"), "[]") })
        assertNull(vault.load("projects.json"))
        // Unsealed bytes in the vault are damage too, for a direct write and for read-modify-write.
        vault.docs["usage.json"] = EagleVault.Row(byteArrayOf(9, 9, 9, 9), null)
        assertTrue(damaged { SecureJson.write(f("usage.json"), "{}") })
        assertNull(vault.load("usage.json"))
        vault.docs["deepmemory/facts.json"] = EagleVault.Row(byteArrayOf(123, 125), null)   // "{}" unsealed
        assertNull(FactStore(f("deepmemory/facts.json")).add("new fact", FactStore.Kind.FACT))
        assertNull(vault.load("deepmemory/facts.json"))
        vault.docs["sovereign_memory.json"] = EagleVault.Row(broken, null)
        assertTrue(damaged { MemoryStore(f("sovereign_memory.json")).save(
            listOf(SovereignMemory.Entry("2", "k", "v", 2))) })
        assertNull(vault.load("sovereign_memory.json"))
        // A record readable through its previous version was recovered: the write goes on.
        val good = SecureJson.encode("""{"v":1}""")
        vault.docs["deepmemory/summaries.json"] = EagleVault.Row(broken, good)
        SecureJson.write(f("deepmemory/summaries.json"), """{"v":2}""")
        assertEquals("""{"v":2}""", SecureJson.text(f("deepmemory/summaries.json")))
    }

    /** A failed or partial restore never clears the damaged state; only a complete one does. */
    @Test fun aFailedRestoreLeavesTheLossReportedAndOnlyACompleteOneClearsIt() {
        vault.docs.clear()
        assertEquals(VaultInstaller.Health.DAMAGED, restart(vault, replaced = true))
        assertTrue(runCatching { VaultInstaller.underOwnerRestore {
            // lost records are restore destinations
            MemoryRestoreDestination.verify(root)
            SecureJson.write(f("projects.json"), "[]")                              // one stage written
            error("stage failed")
        } }.isFailure)
        assertTrue(VaultState.read(root).damaged); assertFalse(SecureJson.restoring)
        assertTrue(damaged { MemoryStore(f("sovereign_memory.json")).load() })
        assertTrue(damaged { SecureJson.write(f("sovereign_memory.json"), "[]") })
        assertEquals("after a restart too", VaultInstaller.Health.DAMAGED, restart(vault))
        VaultInstaller.underOwnerRestore {
            MemoryRestoreDestination.verify(root)
            MemoryStore(f("sovereign_memory.json")).save(listOf(SovereignMemory.Entry("1", "city", "Beirut", 1)))
        }
        assertFalse(VaultState.read(root).damaged)
        assertEquals(VaultInstaller.Health.OK, restart(vault))
        assertEquals("Beirut", MemoryStore(f("sovereign_memory.json")).load().single().value)
    }

    /** The order of a loss and of his decision never depends on the phone's clock. */
    @Test fun aRecordLostAfterHisDecisionIsReportedAlsoWhenTheClockWasSetBack() {
        VaultInstaller.acceptFreshStart(System.currentTimeMillis() + 172_800_000)
        assertEquals(emptyList<String>(), SecureJson.recordsAwaitingOwner())
        vault.docs["projects.json"] = EagleVault.Row(byteArrayOf(1, 2, 3), null)
        assertTrue(damaged { SecureJson.text(f("projects.json")) })
        assertEquals(listOf("projects.json"), SecureJson.recordsAwaitingOwner())
        assertTrue("not replaced either", damaged { SecureJson.write(f("projects.json"), "[]") })
        restart(vault)
        assertEquals("also after a restart", listOf("projects.json"), SecureJson.recordsAwaitingOwner())
        VaultInstaller.acceptFreshStart()
        assertEquals("his decision counts at once", emptyList<String>(), SecureJson.recordsAwaitingOwner())
        SecureJson.write(f("projects.json"), "[]")
        assertEquals("[]", SecureJson.text(f("projects.json")))
    }

    /** Lost while the clock was ahead: his decision after it was corrected still counts, for files and records. */
    @Test fun hisDecisionCoversALossThatCarriesALaterTime() {
        val ahead = System.currentTimeMillis() + 172_800_000
        f("schedules.json.damaged-$ahead-lost").writeText("kept")
        vault.docs.remove("projects.json"); vault.aside += "projects.json" to ahead + 5
        assertEquals(setOf("projects.json", "schedules.json"), SecureJson.recordsAwaitingOwner().toSet())
        VaultInstaller.acceptFreshStart()
        assertEquals(emptyList<String>(), SecureJson.recordsAwaitingOwner())
        assertTrue("kept", f("schedules.json.damaged-$ahead-lost").exists())
    }

    /** Two losses of one file while the clock stands before his decision: both are kept. */
    @Test fun aSecondLossNeverReplacesWhatTheFirstSetAside() {
        VaultInstaller.acceptFreshStart(System.currentTimeMillis() + 172_800_000)
        listOf("first", "second").forEach { broken ->
            f("schedules.json").writeText(broken)
            SecureJson.read(f("schedules.json")) { error("not readable") }
        }
        val kept = root.listFiles()!!.filter { it.name.startsWith("schedules.json.damaged-") }
        assertEquals(setOf("first", "second"), kept.map { it.readText() }.toSet())
    }
}
