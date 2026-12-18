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
        val asked = ArrayList<Pair<String, List<String>>>()
        var rows: List<List<Any?>> = emptyList()
        var transactions = 0
        override fun exec(sql: String, args: Array<Any?>) { executed += sql to args.toList() }
        override fun query(sql: String, args: Array<String>): List<List<Any?>> {
            asked += sql to args.toList()
            return rows
        }
        override fun <T> transaction(block: () -> T): T { transactions++; return block() }
    }

    private fun row(id: String, text: String) = FactRow.of(FactStore.Fact(id, text, FactStore.Kind.FACT, 1L, 1L))

    @Test fun theMigratedMarkIsReadFromTheMetaTable() {
        assertFalse(SqlFactTable(Port()).migrated())
        assertTrue(SqlFactTable(Port().apply { rows = listOf(listOf("1")) }).migrated())
    }

    @Test fun oneWriteIsOneTransactionWithUpsertsDeletesAndTheMark() {
        val port = Port().apply { rows = listOf(listOf(7L)) }
        SqlFactTable(port).write(listOf(row("a", "x y"), row("b", "z")), listOf("c"), markMigrated = true)
        assertEquals(1, port.transactions)
        assertEquals(2, port.executed.count { it.first.startsWith("INSERT INTO facts") })
        assertEquals(2, port.executed.count { it.first.startsWith("INSERT INTO fts") })
        assertEquals(listOf<Any?>("c"), port.executed.single { it.first.startsWith("DELETE FROM facts") }.second)
        assertTrue(port.executed.any { it.first.contains("'migrated'") })
    }

    @Test fun aPlainWriteDoesNotTouchTheMark() {
        val port = Port().apply { rows = listOf(listOf(1L)) }
        SqlFactTable(port).write(listOf(row("a", "x")), emptyList(), markMigrated = false)
        assertTrue(port.executed.none { it.first.contains("'migrated'") })
    }

    @Test fun removingAMissingFactDoesNothingAndAnExistingOneLeavesBothTables() {
        val missing = Port()
        SqlFactTable(missing).write(emptyList(), listOf("gone"), markMigrated = false)
        assertTrue(missing.executed.none { it.first.startsWith("DELETE") })
        val existing = Port().apply { rows = listOf(listOf(3L)) }
        SqlFactTable(existing).write(emptyList(), listOf("here"), markMigrated = false)
        assertEquals(1, existing.executed.count { it.first.startsWith("DELETE FROM fts") })
        assertEquals(1, existing.executed.count { it.first.startsWith("DELETE FROM facts") })
    }

    @Test fun everyIndexAsksForItsOwnColumnInInsertionOrder() {
        val port = Port().apply { rows = listOf(listOf("{}")) }
        val table = SqlFactTable(port)
        FactIndex.values().forEach { assertEquals(listOf("{}"), table.bodies(it, "v")) }
        assertTrue(port.asked.all { it.first.endsWith("ORDER BY seq") })
        assertEquals(FactIndex.values().size, port.asked.map { it.first }.toSet().size)
    }

    @Test fun searchAndCountAndStreaming() {
        val port = Port().apply { rows = listOf(listOf("b1"), listOf("b2")) }
        val table = SqlFactTable(port)
        assertEquals(listOf("b1", "b2"), table.search("\"a\"", 5))
        assertEquals(listOf("\"a\"", "5"), port.asked.last().second)
        val seen = ArrayList<String>()
        table.forEachBody { seen += it }
        assertEquals(listOf("b1", "b2"), seen)
        assertEquals(0L, SqlFactTable(Port()).count())
        assertEquals(9L, SqlFactTable(Port().apply { rows = listOf(listOf("9")) }).count())
    }

    @Test fun theCountIsCountedOnceWhenTheMetaTableDoesNotHoldIt() {
        val port = object : SqlPort {
            override fun exec(sql: String, args: Array<Any?>) = Unit
            override fun query(sql: String, args: Array<String>): List<List<Any?>> =
                if (sql.contains("COUNT(*)")) listOf(listOf(41L)) else emptyList()
            override fun <T> transaction(block: () -> T): T = block()
        }
        assertEquals(41L, SqlFactTable(port).count())
    }

    @Test fun aWriteKeepsTheStoredCountInStep() {
        val port = Port().apply { rows = listOf(listOf("5")) }
        SqlFactTable(port).write(listOf(row("a", "x")), emptyList(), markMigrated = false)
        assertTrue(port.executed.any { it.first.contains("'count'") })
    }

    @Test fun theFlagIsSetBeforeTheImportIsCommitted() {
        val flag = File(tmp.root, "facts-rows.created")
        var flagWhenWritten = false
        val inner = MapTable()
        val table = FlaggedFactTable(object : FactTable by inner {
            override fun write(upserts: List<FactRow>, removed: Collection<String>, markMigrated: Boolean) {
                flagWhenWritten = flag.exists()
            }
        }, flag)
        table.write(emptyList(), emptyList(), markMigrated = false)
        assertFalse(flag.exists())
        table.write(emptyList(), emptyList(), markMigrated = true)
        assertTrue(flagWhenWritten)
    }

    @Test fun theSchemaHasTheFactsFullTextAndMetaTables() {
        val all = SqlFactTable.SCHEMA.joinToString(" ")
        assertTrue(all.contains("facts(") && all.contains("fts5") && all.contains("meta("))
    }
}
