package org.ecangi.agent.iaaa.deepmemory

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreCatalogTest {
    // Every persisted file or preference name written as a string literal in app/src/main.
    private val fileLiteral = Regex("\"([A-Za-z0-9_./-]+\\.(?:json|enc|eagle|md))\"")
    private val prefsLiteral = Regex("getSharedPreferences\\(\"([A-Za-z0-9_]+)\"")
    // Generic suffixes and the backup-internal temp name are not store names.
    private val ignored = setOf(".json", "_trash.json")

    private fun sourceNames(): Set<String> {
        val root = File("src/main/java")
        assertTrue("run from app/ module dir", root.isDirectory)
        val found = mutableSetOf<String>()
        root.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.forEach { f ->
            val text = f.readText()
            fileLiteral.findAll(text).forEach { found += it.groupValues[1] }
            prefsLiteral.findAll(text).forEach { found += it.groupValues[1] }
        }
        return found - ignored
    }

    @Test fun everyStoreNamedInTheSourceIsInTheCatalog() {
        val missing = sourceNames() - StoreCatalog.names
        assertEquals("stores missing from StoreCatalog: $missing", emptySet<String>(), missing)
    }

    @Test fun everyCatalogEntryIsStillUsedInTheSource() {
        val stale = StoreCatalog.names - sourceNames()
        // Stores built from dynamic names (e.g. project files) are allowed to be absent from literals.
        val allowedDynamic = setOf("chat_sessions.json", "projects.json", "memory-restore-progress", "Eagle-memory.md", "eagle_diag", "eagle_stop")
        assertEquals("catalog entries not found in source: $stale", emptySet<String>(), stale - allowedDynamic)
    }

    @Test fun backupCoversAllBackedUpClassAndNothingElse() {
        assertEquals(setOf("deepmemory/facts.json", "deepmemory/summaries.json", "chat_sessions.json", "sovereign_memory.json", "projects.json"),
            StoreCatalog.backedUp().toSet())
    }
}
