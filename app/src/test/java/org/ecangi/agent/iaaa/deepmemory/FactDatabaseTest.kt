package org.ecangi.agent.iaaa.deepmemory

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FactDatabaseTest {
    private class Port : SqlPort {
        var rows: (String) -> List<List<Any?>> = { emptyList() }
        override fun exec(sql: String, args: Array<Any?>) {}
        override fun query(sql: String, args: Array<String>) = rows(sql)
        override fun <T> transaction(block: () -> T): T = block()
    }

    private class Table : FactTable {
        var writes = 0
        override fun migrated() = false
        override fun bodies(by: FactIndex, value: String) = emptyList<String>()
        override fun forEachBody(each: (String) -> Unit) {}
        override fun search(match: String, limit: Int) = emptyList<String>()
        override fun count() = 0L
        override fun write(upserts: List<FactRow>, removed: Collection<String>, markMigrated: Boolean) { writes++ }
    }

    @Test fun migratedAndCountComeFromTheMetaTable() {
        val port = Port()
        assertFalse(SqlFactTable(port).migrated())
        port.rows = { if (it.contains("'migrated'")) listOf(listOf("1")) else if (it.contains("'count'")) listOf(
            listOf("42")) else emptyList() }
        val table = SqlFactTable(port)
        assertTrue(table.migrated())
        assertEquals(42L, table.count())
    }

    @Test fun theMigrationFlagIsWrittenBeforeTheImportIsCommittedAndNeverForOrdinaryWrites() {
        val flag = File.createTempFile("flag", ".txt").also { it.delete() }
        val inner = Table()
        val table = FlaggedFactTable(inner, flag)
        table.write(emptyList(), emptyList(), false)
        assertFalse(flag.exists())
        table.write(emptyList(), emptyList(), true)
        assertTrue(flag.exists())
        assertEquals(2, inner.writes)
        flag.delete()
    }

    @Test fun theSchemaCreatesTheFactsTheSearchTableAndTheMetaTable() {
        val schema = SqlFactTable.SCHEMA.joinToString(" ")
        assertTrue(schema.contains("facts(") && schema.contains("USING fts5") && schema.contains("meta("))
    }

    @Test fun cachedCountDoesNotScanTheMillionRowsAndStreamingDoesNotMaterializeAList() {
        var queries = 0
        var streams = 0
        val port = object : SqlPort {
            override fun exec(sql: String, args: Array<Any?>) = error("Read-only fixture")
            override fun query(sql: String, args: Array<String>): List<List<Any?>> {
                queries++
                assertEquals("SELECT v FROM meta WHERE k = 'count'",sql)
                return listOf(listOf("1000000"))
            }
            override fun stream(sql: String, args: Array<String>, each: (List<Any?>) -> Unit) {
                streams++
                assertEquals("SELECT body FROM facts ORDER BY seq",sql)
                each(listOf("first")); each(listOf("second"))
            }
            override fun <T> transaction(block: () -> T): T = error("Read-only fixture")
        }
        val table = SqlFactTable(port)
        assertEquals(1_000_000L,table.count())
        val bodies = mutableListOf<String>()
        table.forEachBody { bodies += it }
        assertEquals(listOf("first","second"),bodies)
        assertEquals(1,queries)
        assertEquals(1,streams)
    }

    @Test fun searchBindsTheQueryAndLimitAndFiltersTrashedRows() {
        val port = object : SqlPort {
            override fun exec(sql: String, args: Array<Any?>) = error("Read-only fixture")
            override fun query(sql: String, args: Array<String>): List<List<Any?>> {
                assertTrue(sql.contains("facts.trashed = 0"))
                assertTrue(sql.contains("fts MATCH ?"))
                assertTrue(sql.contains("LIMIT ?"))
                assertEquals(listOf("\"quasar\"","17"),args.toList())
                return listOf(listOf("body"))
            }
            override fun <T> transaction(block: () -> T): T = error("Read-only fixture")
        }
        assertEquals(listOf("body"),SqlFactTable(port).search("\"quasar\"",17))
    }
}
