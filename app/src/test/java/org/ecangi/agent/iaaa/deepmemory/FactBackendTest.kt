package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FactBackendTest {
    private class FixtureTable(private val raw: String) : FactTable {
        var imported = false
        var writes = 0
        override fun migrated() = imported
        override fun bodies(by: FactIndex, value: String) = listOf(raw)
        override fun forEachBody(each: (String) -> Unit) = each(raw)
        override fun search(match: String, limit: Int) = listOf(raw)
        override fun count() = 1L
        override fun write(upserts: List<FactRow>, removed: Collection<String>, markMigrated: Boolean) {
            writes++
            imported = imported || markMigrated
        }
    }
    @Test fun legacyImportRunsOnlyOnceAndAnUnavailableBackendCannotReadOrWrite() {
        val fact = FactStore.Fact("fixture","synthetic fact",FactStore.Kind.FACT,1L,1L)
        val table = FixtureTable(FactRow.of(fact).body)
        var imports = 0
        val backend = RowFactBackend(table) { imports++; listOf(fact) }
        assertEquals(1L,backend.count())
        assertEquals(fact,backend.byId(fact.id))
        assertEquals(1,imports)
        assertEquals(1,table.writes)
        val unavailable = UnavailableFactBackend("fixture fault")
        assertFalse(unavailable.healthy())
        assertTrue(runCatching { unavailable.count() }.exceptionOrNull() is SecureJson.Damaged)
        assertTrue(runCatching { unavailable.write(listOf(fact),emptyList()) }.exceptionOrNull() is SecureJson.Damaged)
    }

    @Test fun aCorruptedAuthoritativeRowIsNeverSilentlyReportedAsAbsent() {
        val table = FixtureTable("{malformed").also { it.imported = true }
        val backend = RowFactBackend(table) { error("Migrated store must never fall back") }
        assertTrue(runCatching { backend.matching(FactIndex.ID,"fixture") }.exceptionOrNull() is SecureJson.Damaged)
        assertTrue(backend.damaged != null)
        assertFalse(backend.healthy())
        assertTrue(runCatching { backend.write(emptyList(), emptyList()) }.exceptionOrNull() is SecureJson.Damaged)
        assertEquals(0, table.writes)
        val fresh = RowFactBackend(FixtureTable("{malformed").also { it.imported = true }) { error("No fallback") }
        val store = FactStore(java.io.File("unused"), fresh)
        assertEquals(null, store.backupJson())
        assertFalse(store.healthy())
    }
}
