package org.ecangi.agent.iaaa.deepmemory

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SqlFactTableTest {
    @get:Rule val tmp = TemporaryFolder()

    private class Port : SqlPort {
        val executed = ArrayList<Pair<String, List<Any?>>>()
        var rows: List<List<Any?>> = emptyList()
        var transactions = 0
        override fun exec(sql: String, args: Array<Any?>) { executed += sql to args.toList() }
        override fun query(sql: String, args: Array<String>) = rows
        override fun <T> transaction(block: () -> T): T { transactions++; return block() }
    }

    @Test fun theMigratedMarkIsReadFromTheMetaTable() {
        assertFalse(SqlFactTable(Port()).migrated())
        assertTrue(SqlFactTable(Port().apply { rows = listOf(listOf("1")) }).migrated())
    }

    @Test fun oneWriteIsOneTransactionWithUpsertsDeletesAndTheMark() {
        val port = Port()
        SqlFactTable(port).write(mapOf("a" to "{}", "b" to "{}"), listOf("c"), markMigrated = true)
        assertEquals(1, port.transactions)
        assertEquals(2, port.executed.count { it.first.startsWith("INSERT OR REPLACE INTO facts") })
        assertEquals(listOf<Any?>("c"), port.executed.single { it.first.startsWith("DELETE") }.second)
        assertTrue(port.executed.any { it.first.contains("'migrated'") })
    }

    @Test fun aPlainWriteDoesNotTouchTheMark() {
        val port = Port()
        SqlFactTable(port).write(mapOf("a" to "{}"), emptyList(), markMigrated = false)
        assertTrue(port.executed.none { it.first.contains("'migrated'") })
    }

    @Test fun bodiesAreStreamedOutOfTheFactsTable() {
        val port = Port().apply { rows = listOf(listOf("x"), listOf("y")) }
        val seen = ArrayList<String>()
        SqlFactTable(port).forEachBody { seen += it }
        assertEquals(listOf("x", "y"), seen)
    }

    @Test fun theFlagIsSetBeforeTheImportIsCommitted() {
        val flag = File(tmp.root, "facts-rows.created")
        var flagWhenWritten = false
        val inner = object : FactTable {
            override fun migrated() = false
            override fun forEachBody(each: (String) -> Unit) = Unit
            override fun write(upserts: Map<String, String>, removed: Collection<String>, markMigrated: Boolean) {
                flagWhenWritten = flag.exists()
            }
        }
        val table = FlaggedFactTable(inner, flag)
        table.write(emptyMap(), emptyList(), markMigrated = false)
        assertFalse(flag.exists())
        table.write(emptyMap(), emptyList(), markMigrated = true)
        assertTrue(flagWhenWritten)
    }

    @Test fun theSchemaHasTheFactsAndMetaTables() {
        val all = SqlFactTable.SCHEMA.joinToString(" ")
        assertTrue(all.contains("facts(") && all.contains("meta("))
    }
}
