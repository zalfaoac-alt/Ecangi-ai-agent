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

    @Test fun documentFrequencyUsesParameterBindingAndSkipsEmptyQueries() {
        var calls = 0
        val port = object : SqlPort {
            override fun exec(sql: String,args: Array<Any?>) = error("Read-only fixture")
            override fun query(sql: String,args: Array<String>): List<List<Any?>> {
                calls++
                assertEquals("SELECT term, doc FROM vocab WHERE term IN (?,?)",sql)
                assertEquals(listOf("école","ابحاث"),args.toList())
                return listOf(listOf("école",12L),listOf("ابحاث",3L))
            }
            override fun <T> transaction(block: () -> T): T = error("Read-only fixture")
        }
        val archive = SqlArchive(port)
        assertTrue(archive.docFrequency(emptyList()).isEmpty())
        assertEquals(0,calls)
        assertEquals(mapOf("école" to 12L,"ابحاث" to 3L),archive.docFrequency(listOf("école","ابحاث")))
        assertEquals(1,calls)
    }

    @Test fun archiveRowsAndProgressMarksAreWrittenInOneTransactionWithoutDuplicateIndexRows() {
        val operations = mutableListOf<String>()
        var active = false
        val port = object : SqlPort {
            override fun exec(sql: String,args: Array<Any?>) {
                assertTrue(active)
                operations += sql
            }
            override fun query(sql: String,args: Array<String>): List<List<Any?>> {
                assertTrue(active)
                assertEquals("SELECT changes(), last_insert_rowid()",sql)
                return listOf(listOf(0L,7L))
            }
            override fun <T> transaction(block: () -> T): T {
                active = true
                return try { block() } finally { active = false }
            }
        }
        SqlArchive(port).add(listOf(ArchiveIndex.Row("fixture","already present")),mapOf("fixture_session" to 42L))
        assertEquals(2,operations.size)
        assertTrue(operations[0].startsWith("INSERT OR IGNORE INTO items"))
        assertTrue(operations[1].startsWith("INSERT OR REPLACE INTO marks"))
    }
}
