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
        // A migrated phone: the vault is the authority.
        VaultState.write(root, VaultState(migrated = true))
        assertEquals(VaultInstaller.Health.OK, VaultInstaller.installWith(root) { VaultInstaller.Opened(vault, false) })
        seed()
    }

    @After fun tearDown() {
        SecureJson.vault = null; SecureJson.unavailableRoot = null; SecureJson.vaultDamaged = false; SecureJson.acknowledgedAt = 0
        SecureJson.vaultAuthority = false; SecureJson.setAside = null; DeviceKey.override = null; root.deleteRecursively()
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
        assertTrue("$what: decisions for backup", damaged { ImprovementProposals.Decisions(f("improvement_decisions.json")).strict() })
        runCatching { ImprovementProposals.Decisions(f("improvement_decisions.json")).set("q", ImprovementProposals.Status.LATER) }
        assertTrue("$what: restore preflight", damaged { MemoryRestoreDestination.verify(root) })
        assertEquals("$what: nothing stored changed", before, vault.docs.mapValues { it.value.body.toList() })
    }

    @Test fun aDatabaseReplacedAfterDamageIsNeverAnEmptyMemory() {
        val keep = vault.docs.toMap()
        vault.docs.clear()                       // the fresh database after the damaged one was set aside
        SecureJson.vault = null
        assertEquals(VaultInstaller.Health.DAMAGED, VaultInstaller.installWith(root) { VaultInstaller.Opened(vault, true) })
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
        listOf("sovereign_memory.json", "deepmemory/facts.json", "deepmemory/summaries.json", "projects.json", "usage.json",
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
        // At the next start they are imported into the vault (never lost), then never read as files again.
        VaultMigration.run(vault)
        assertEquals(99L, UsageLedger(f("usage.json")).day(day)!!.calls)
        assertFalse(f("usage.json").exists())
    }
}
