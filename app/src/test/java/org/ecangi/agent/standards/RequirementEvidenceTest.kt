package org.ecangi.agent.standards

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * QA-01, QA-02: each of the 462 requirements names the tests that show it, and says what is still open. A test that is
 * renamed, removed or switched off breaks this one, so no requirement can lose its evidence unseen.
 */
class RequirementEvidenceTest {
    private class Requirement(val id: String, val words: String, val tests: List<String>, val open: String)

    private val root = listOf(File("."), File("..")).first { File(it, "docs/standards").isDirectory }
    private val register = File(root, "docs/standards/requirement-evidence.tsv").readLines().filter { it.isNotBlank() && !it.startsWith("#") }
        .map { row -> row.split('\t').let { Requirement(it[0], it[1], it[2].split(' ').filter(String::isNotEmpty), it[3]) } }

    private val areas = mapOf("TXT" to 25, "LNG" to 15, "CHT" to 20, "STR" to 15, "ATT" to 25, "PRV" to 15, "ART" to 20, "VIS" to 20,
        "IMG" to 15, "MEM" to 20, "SRC" to 15, "COM" to 20, "VOI" to 20, "TLS" to 20, "ACT" to 20, "AUT" to 15, "NTF" to 15, "SEC" to 25,
        "PRC" to 20, "MOD" to 15, "UI" to 20, "REL" to 20, "DIA" to 15, "ACC" to 12, "QA" to 20)

    /** Class to its tests, from the sources of both kinds of test. */
    private val written: Map<String, Set<String>> by lazy {
        val heads = Regex("(?m)^(?:internal |abstract |open )*class (\\w+)")
        val test = Regex("@Test[^\\n]*?(?:\\n\\s*(?:@[^\\n]*\\n\\s*)*)?\\s*fun `?(\\w[^(`]*)`?\\(")
        listOf("test", "androidTest").flatMap { File(root, "app/src/$it").walkTopDown() }.filter { it.extension == "kt" }.flatMap { file ->
            val text = file.readText()
            val starts = heads.findAll(text).toList()
            starts.mapIndexed { at, head ->
                val end = starts.getOrNull(at + 1)?.range?.first ?: text.length
                head.groupValues[1] to test.findAll(text.substring(head.range.first, end))
                    .filterNot { "@Ignore" in it.value }.map { it.groupValues[1] }.toSet()
            }
        }.filter { it.second.isNotEmpty() }.toMap()
    }

    private fun exists(name: String): Boolean {
        val tests = written[name.substringBefore('.')] ?: return false
        return '.' !in name || name.substringAfter('.') in tests
    }

    @Test fun `the register holds every requirement once`() {
        assertEquals(462, register.size)
        assertEquals(register.size, register.map { it.id }.toSet().size)
        assertEquals(areas, register.groupingBy { it.id.substringBefore('-') }.eachCount())
        areas.forEach { (area, count) ->
            assertEquals((1..count).map { "$area-%02d".format(it) }.toSet(), register.map { it.id }.filter { it.startsWith("$area-") }.toSet())
        }
        assertEquals(emptyList<String>(), register.filter { it.words.isBlank() }.map { it.id })
    }

    @Test fun `every test it names is there and is a test`() {
        assertTrue("${written.size}", written.size > 1_000)
        assertEquals(emptyList<String>(), register.flatMap { one -> one.tests.filterNot(::exists).map { "${one.id}: $it" } })
        assertTrue(!exists("RequirementEvidenceTest.noSuchTest") && !exists("NoSuchTest"))
    }

    @Test fun `a requirement without a test says why`() {
        assertEquals(emptyList<String>(), register.filter { it.tests.isEmpty() && it.open.isBlank() }.map { it.id })
        val rules = listOf("ART-07", "IMG-12", "QA-16", "QA-18")   // nothing here may look finished before he or a phone has shown it
        assertEquals(emptyList<String>(), rules.filter { id -> register.single { it.id == id }.open.isBlank() })
    }
}
