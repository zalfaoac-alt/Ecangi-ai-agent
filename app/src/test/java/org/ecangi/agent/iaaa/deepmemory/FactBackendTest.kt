package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FactBackendTest {
    @Test fun everyIndexQuestionIsParameterisedExceptTheTwoWholeColumnOnes() {
        assertEquals("id = ?", FactIndex.ID.where)
        assertEquals("norm = ?", FactIndex.NORM.where)
        assertTrue(FactIndex.values().all { it.where.contains("?") })
    }

    @Test fun byIdAndWithNormAskTheMatchingQuestion() {
        val asked = mutableListOf<FactIndex>()
        val backend = object : FactBackend {
            override val damaged: String? = null
            override fun healthy() = true
            override fun matching(by: FactIndex, value: String): List<FactStore.Fact> { asked += by;
                return emptyList() }
            override fun search(match: String, limit: Int) = emptyList<FactStore.Fact>()
            override fun count() = 0L
            override fun scan(each: (FactStore.Fact) -> Unit) {}
            override fun write(upserts: List<FactStore.Fact>, removed: List<String>) {}
        }
        backend.byId("x")
        backend.withNorm("y")
        assertEquals(listOf(FactIndex.ID, FactIndex.NORM), asked)
    }

    private class FixtureTable(private val raw: String, private val scanPrefix: String? = null) : FactTable {
        var imported = false
        var writes = 0
        override fun migrated() = imported
        override fun bodies(by: FactIndex, value: String) = listOf(raw)
        override fun forEachBody(each: (String) -> Unit) {
            scanPrefix?.let(each)
            each(raw)
        }
        override fun search(match: String, limit: Int) = listOf(raw)
        override fun count() = 1L
        override fun write(upserts: List<FactRow>, removed: Collection<String>, markMigrated: Boolean) {
            writes++
            imported = imported || markMigrated
        }
    }
    @Test fun aCorruptedAuthoritativeRowIsNeverSilentlyReportedAsAbsent() {
        val table = FixtureTable("{malformed").also { it.imported = true }
        val backend = RowFactBackend(table, { error("Migrated store must never fall back") })
        assertTrue(runCatching { backend.matching(FactIndex.ID,"fixture") }.exceptionOrNull() is SecureJson.Damaged)
        assertTrue(backend.damaged != null)
        assertFalse(backend.healthy())
        assertTrue(runCatching { backend.write(emptyList(), emptyList()) }.exceptionOrNull() is SecureJson.Damaged)
        assertEquals(0, table.writes)
    }

    @Test fun aValidPrefixBeforeACorruptedFactIsNeverBackedUp() {
        val valid = FactStore.Fact("fixture", "synthetic fact", FactStore.Kind.FACT, 1L, 1L)
        val partial = FixtureTable("{malformed", FactStore.encode(valid).toString()).also { it.imported = true }
        val fresh = RowFactBackend(partial, { error("No fallback") })
        val store = FactStore(java.io.File("unused"), fresh)
        assertEquals(null, store.backupJson())
        assertFalse(store.healthy())
    }

    @Test fun legacyImportRunsOnlyOnceAndAnUnavailableBackendCannotReadOrWrite() {
        val fact = FactStore.Fact("fixture","synthetic fact",FactStore.Kind.FACT,1L,1L)
        val table = FixtureTable(FactRow.of(fact).body)
        var imports = 0
        val backend = RowFactBackend(table, { imports++; listOf(fact) })
        assertEquals(1L,backend.count())
        assertEquals(fact,backend.byId(fact.id))
        assertEquals(1,imports)
        assertEquals(1,table.writes)
        val unavailable = UnavailableFactBackend("fixture fault")
        assertFalse(unavailable.healthy())
        assertTrue(runCatching { unavailable.count() }.exceptionOrNull() is SecureJson.Damaged)
        assertTrue(runCatching { unavailable.write(listOf(fact),emptyList()) }.exceptionOrNull() is SecureJson.Damaged)
    }
}
