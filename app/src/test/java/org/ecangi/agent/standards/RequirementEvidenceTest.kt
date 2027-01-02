package org.ecangi.agent.standards

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    private val register = File(root, "docs/standards/requirement-evidence.tsv").readLines().filter {
        it.isNotBlank() && !it.startsWith("#") }
        .map { row -> row.split('\t').let { Requirement(it[0], it[1], it[2].split(' ').filter(String::isNotEmpty),
            it[3]) } }

    private val areas = mapOf("TXT" to 25, "LNG" to 15, "CHT" to 20, "STR" to 15, "ATT" to 25, "PRV" to 15,
        "ART" to 20, "VIS" to 20,
        "IMG" to 15, "MEM" to 20, "SRC" to 15, "COM" to 20, "VOI" to 20, "TLS" to 20, "ACT" to 20, "AUT" to 15,
            "NTF" to 15, "SEC" to 25,
        "PRC" to 20, "MOD" to 15, "UI" to 20, "REL" to 20, "DIA" to 15, "ACC" to 12, "QA" to 20)

    /**
     * Class to its tests, from the sources of both kinds of test. What really ran is checked after each run, by
     * requirement_evidence.py.
     */
    private val sources by lazy {
        listOf("test", "androidTest").flatMap { File(root, "app/src/$it").walkTopDown() }.filter {
            it.extension == "kt" }.map { it.readText() }
    }
    private val written by lazy { sources.flatMap { TestSource.testsIn(it).entries }.filter { it.value.isNotEmpty() }
        .associate { it.key to it.value } }
    private val switchedOff by lazy { sources.flatMap { TestSource.testsIn(it, on = false).entries }.filter {
        it.value.isNotEmpty() }.associate { it.key to it.value } }

    private fun exists(name: String): Boolean {
        val owner = name.substringBefore('.')
        val tests = written[owner] ?: return false
        // A whole class is evidence only while every test in it is switched on.
        return if ('.' in name) name.substringAfter('.') in tests else switchedOff[owner].isNullOrEmpty()
    }

    @Test fun `the register holds every requirement once`() {
        assertEquals(462, register.size)
        assertEquals(register.size, register.map { it.id }.toSet().size)
        assertEquals(areas, register.groupingBy { it.id.substringBefore('-') }.eachCount())
        areas.forEach { (area, count) ->
            assertEquals((1..count).map { "$area-%02d".format(it) }.toSet(), register.map { it.id }
                .filter { it.startsWith("$area-") }.toSet())
        }
        assertEquals(emptyList<String>(), register.filter { it.words.isBlank() }.map { it.id })
    }

    @Test fun `every test it names is there and is a test`() {
        assertTrue("${written.size}", written.size > 1_000)
        assertEquals(emptyList<String>(), register.flatMap { one -> one.tests.filterNot(::exists).map {
            "${one.id}: $it" } })
        assertTrue(!exists("RequirementEvidenceTest.noSuchTest") && !exists("NoSuchTest"))
    }

    /** Dot, QF-03: however a test is switched off, it is no evidence. */
    @Test fun `a test that is switched off is not there`() {
        fun tests(code: String) = TestSource.testsIn(code.replace("AT", "@"))["Sample"].orEmpty()
        val on = "class Sample {\n    ATTest fun works() {}\n    ATTest(timeout = 5)\n    fun `in words`() {}\n    " +
            "fun helper() {}\n}"
        assertEquals(setOf("works", "in words"), tests(on))
        listOf("ATIgnore ATTest fun works()", "ATTest ATIgnore fun works()", "ATIgnore\n    ATTest\n    fun works()",
            "ATTest\n    ATIgnore(\"later (soon)\")\n    fun works()",
            "ATorg.junit.Ignore ATTest fun works()",
                "ATTest /* why */ ATorg.junit.Ignore(\"x\") // so\n    fun works()", "// ATTest\n    fun works()",
                "fun works()",
            "ATTest fun other()").forEach { assertFalse(it, "works" in tests(on.replace("ATTest fun works()", it))) }
        listOf("ATIgnore\n", "ATIgnore(\"later\") ", "ATorg.junit.Ignore\n",
            "ATRunWith(Any::class)\nATIgnore\ninternal ").forEach {
            assertEquals(it, emptySet<String>(), tests(it + on)) }
        assertEquals(emptySet<String>(), tests("import org.junit.Ignore as Later\n" + on.replace("ATTest",
            "ATLater ATTest")))
        assertEquals(setOf("works"), TestSource.testsIn(on.replace("ATTest fun works()",
            "@org.junit.Ignore @Test fun works()").replace("AT", "@"), on = false)["Sample"])
        assertEquals("only its own class", setOf("works"),
            tests("ATIgnore class First { ATTest fun a() {} }\nclass Sample { ATTest fun works() {} }"))
    }

    @Test fun `a requirement without a test says why`() {
        assertEquals(emptyList<String>(), register.filter { it.tests.isEmpty() && it.open.isBlank() }.map { it.id })
        // nothing here may look finished before he or a phone has shown it
        val rules = listOf("ART-07", "IMG-12", "QA-16", "QA-18")
        assertEquals(emptyList<String>(), rules.filter { id -> register.single { it.id == id }.open.isBlank() })
    }
}

/**
 * Reads which tests a source file really switches on: strings and comments are no code, and annotations stand in any
 * order.
 */
internal object TestSource {
    private val token = Regex(
        "\"\"\".*?\"\"\"|\"(?:\\\\.|[^\"\\\\\n])*\"|'(?:\\\\[^']*|[^'\\\\])'|`[^`\n]*`|//[^\n]*|/\\*.*?\\*/",
        RegexOption.DOT_MATCHES_ALL)
    private const val NOTES = "((?:@[\\w.:]+(?:\\((?:[^()]|\\([^()]*\\))*\\))?\\s*)*)"
    private const val WORDS =
        "(?:(?:private|internal|public|protected|abstract|open|final|override|suspend|data|sealed)\\s+)*"
    private val head = Regex("(?m)^" + NOTES + WORDS + "class (\\w+)")
    private val function = Regex(NOTES + WORDS + "fun\\s+(`[^`\n]*`|\\w+)\\s*\\(")
    private val note = Regex("@([\\w.:]+)")
    private val renamed = Regex("import org\\.junit\\.Ignore as (\\w+)")

    /** The tests that are switched on, or those that are not. */
    fun testsIn(source: String, on: Boolean = true): Map<String, Set<String>> {
        val code = token.replace(source) { found ->
            when (found.value.first()) { '"' -> "\"\""; '\'' -> "' '"; '`' -> found.value; else -> " " }
        }
        val off = renamed.findAll(code).map { it.groupValues[1] }.toSet() + "Ignore"
        fun notes(text: String) = note.findAll(text).map { it.groupValues[1].substringAfterLast('.').substringAfterLast(
            ':') }.toSet()
        val heads = head.findAll(code).toList()
        return heads.mapIndexed { at, found ->
            val body = code.substring(found.range.last + 1, heads.getOrNull(at + 1)?.range?.first ?: code.length)
            val all = notes(found.groupValues[1]).none(off::contains)
            found.groupValues[2] to function.findAll(body).map {
                notes(it.groupValues[1]) to it.groupValues[2].trim('`') }
                .filter { (notes, _) -> "Test" in notes && (all && notes.none(off::contains)) == on }.map { it.second }
                    .toSet()
        }.toMap()
    }
}
