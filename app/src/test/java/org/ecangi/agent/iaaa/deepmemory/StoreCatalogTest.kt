package org.ecangi.agent.iaaa.deepmemory

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreCatalogTest {
    // Persisted file names written as string literals in app/src/main.
    private val fileLiteral = Regex("\"([A-Za-z0-9_./-]+\\.(?:json|jsonl|enc|eagle|md|db|created))\"")
    // Preference stores named directly, or through a constant declared in the same file.
    private val prefsLiteral = Regex("getSharedPreferences\\(\"([A-Za-z0-9_]+)\"")
    private val prefsConstant = Regex("getSharedPreferences\\(([A-Z_][A-Z0-9_]*)\\s*[,)]")
    private fun constant(text: String, id: String) =
        Regex("const val $id\\s*=\\s*\"([^\"]+)\"").find(text)?.groupValues?.get(1)
    // Generic suffixes, the trash companion and the files inside the library's and the meaning folder are not store
    // names.
    private val ignored = setOf(".json", "_trash.json", ".pages.json", "index.json", "learnt.json", "write.ahead.json")

    private fun sourceNames(): Set<String> {
        val root = File("src/main/java")
        assertTrue("run from app/ module dir", root.isDirectory)
        val found = mutableSetOf<String>()
        root.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") &&
            it.name != "StoreCatalog.kt" }.forEach { f ->
            val text = f.readText()
            if (text.contains("\"background-research\"")) found += "background-research"
            if (text.contains("\"work-log\"")) found += "work-log"
            if (text.contains("\"research-library\"")) found += "research-library"
            if (f.name == "MeaningMemory.kt" && text.contains("DIR = \"meaning\"")) found += "meaning"
            fileLiteral.findAll(text).forEach { found += it.groupValues[1] }
            prefsLiteral.findAll(text).forEach { found += it.groupValues[1] }
            prefsConstant.findAll(text).forEach { m ->
                found += requireNotNull(constant(text, m.groupValues[1])) {
                    "unresolved preferences constant ${m.groupValues[1]} in ${f.name}" }
            }
        }
        return found - ignored
    }

    @Test fun everyStoreNamedInTheSourceIsInTheCatalog() {
        val missing = sourceNames() - StoreCatalog.names
        assertEquals("stores missing from StoreCatalog: $missing", emptySet<String>(), missing)
    }

    @Test fun everyCatalogEntryIsStillUsedInTheSource() {
        // Names built at run time (restore journal, preferences reached through helpers) are allowed to be absent.
        val allowedDynamic = setOf("memory-restore-progress", "eagle_diag", "eagle_stop", "dynamic_provider_registry",
            "ignacio_dynamic_provider_registry_v1")
        val stale = StoreCatalog.names - sourceNames() - allowedDynamic
        assertEquals("catalog entries not found in source: $stale", emptySet<String>(), stale)
    }

    @Test fun theBackupCarriesExactlyTheBackedUpClass() {
        assertEquals(StoreCatalog.backedUp().toSet(), StoreCatalog.CORE + BackupExtras.covered)
    }

    @Test fun everyVaultStoreIsCatalogedAndNoReplayStateIsInTheVault() {
        val byName = StoreCatalog.entries.associateBy { it.name }
        VaultRouting.ROUTED.forEach { name ->
            assertEquals("$name must be an owner memory store", StoreCatalog.Class.BACKED_UP, byName[name]?.cls)
        }
    }

    @Test fun promisesAreBackedUpExtrasNotAnExecutableStore() {
        val record = StoreCatalog.entries.single { it.name == "promises.json" }
        assertEquals(StoreCatalog.Class.BACKED_UP, record.cls)
        assertTrue(record.name in BackupExtras.covered)
        assertTrue(record.name !in StoreCatalog.CORE)
    }

    @Test fun nothingSecretOrReplayableIsCarriedByTheBackup() {
        val carried = StoreCatalog.CORE + BackupExtras.covered
        StoreCatalog.entries.filter { it.cls != StoreCatalog.Class.BACKED_UP }.forEach {
            assertTrue("${it.name} must not be in the backup", it.name !in carried)
        }
    }

    @Test fun integratedRadarOvernightAndStopStateNeverReplayAcrossBackup() {
        val entries = StoreCatalog.entries.associateBy { it.name }
        listOf("radar_state.json", "overnight_plan.json", "eagle_stop_guard.created", "background-research").forEach {
            name ->
            assertEquals(StoreCatalog.Class.EXCLUDED, entries[name]?.cls)
            assertTrue(name !in StoreCatalog.CORE + BackupExtras.covered)
        }
        assertEquals(StoreCatalog.Class.BACKED_UP, entries["promises.json"]?.cls)
    }

    @Test fun predictiveConsentAndRevocationNeverReplayAcrossBackup() {
        val entries = StoreCatalog.entries.associateBy { it.name }
        listOf("predictive_authority", "predictive-revoked.created").forEach { name ->
            assertEquals(StoreCatalog.Class.EXCLUDED, entries[name]?.cls)
            assertTrue(name !in StoreCatalog.CORE + BackupExtras.covered)
            assertTrue(name !in VaultRouting.ROUTED)
        }
        assertEquals(StoreCatalog.Class.BACKED_UP, entries["sovereign_memory.json"]?.cls)
    }
}
