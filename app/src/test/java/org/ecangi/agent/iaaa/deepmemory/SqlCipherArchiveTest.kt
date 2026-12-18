package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SqlCipherArchiveTest {
    private class Port : SqlPort {
        val executed = mutableListOf<String>()
        var rows: (String) -> List<List<Any?>> = { emptyList() }
        var inTransaction = 0
        override fun exec(sql: String, args: Array<Any?>) { executed += sql }
        override fun query(sql: String, args: Array<String>) = rows(sql)
        override fun <T> transaction(block: () -> T): T { inTransaction++; return block() }
    }

    @Test fun addRunsInOneTransactionAndMovesTheMarks() {
        val port = Port()
        port.rows = { if (it.startsWith("SELECT changes()")) listOf(listOf(1L, 7L)) else emptyList() }
        SqlArchive(port).add(listOf(ArchiveIndex.Row("r1", "dentist on friday")), mapOf("s" to 5L))
        assertEquals(1, port.inTransaction)
        assertTrue(port.executed.any { it.startsWith("INSERT OR IGNORE INTO items") })
        assertTrue(port.executed.any { it.startsWith("INSERT INTO fts") })
        assertTrue(port.executed.any { it.contains("INTO marks") })
    }

    @Test fun aRowThatWasAlreadyThereIsNotIndexedTwice() {
        val port = Port()
        port.rows = { if (it.startsWith("SELECT changes()")) listOf(listOf(0L, 7L)) else emptyList() }
        SqlArchive(port).add(listOf(ArchiveIndex.Row("r1", "x")), emptyMap())
        assertTrue(port.executed.none { it.startsWith("INSERT INTO fts") })
    }

    @Test fun readsMapRowsAndCounts() {
        val port = Port()
        port.rows = {
            when {
                it.startsWith("SELECT session") -> listOf(listOf("s", 9L))
                it.startsWith("SELECT COUNT") -> listOf(listOf(3L))
                it.startsWith("SELECT items.ref") -> listOf(listOf("r", "t"))
                else -> emptyList()
            }
        }
        val archive = SqlArchive(port)
        assertEquals(mapOf("s" to 9L), archive.marks())
        assertEquals(3L, archive.count())
        assertEquals("r", archive.search("\"t\"", 5).single().ref)
        assertTrue(archive.docFrequency(emptyList()).isEmpty())
    }
}
