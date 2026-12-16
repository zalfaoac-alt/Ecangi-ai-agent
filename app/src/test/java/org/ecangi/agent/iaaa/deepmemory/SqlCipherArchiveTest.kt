package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SqlCipherArchiveTest {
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
