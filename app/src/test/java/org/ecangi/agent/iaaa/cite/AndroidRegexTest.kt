package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A brace that closes nothing compiles in the JVM of these tests and crashes on a phone, whose patterns are read by
 * ICU (the formula screen, 26 Dec 2026). Every pattern written in the app is read here with the phone's rule.
 */
class AndroidRegexTest {
    private val quoted = Regex("\"\"\"(.*?)\"\"\"|\"((?:[^\"\\\\\\n]|\\\\.)*)\"", RegexOption.DOT_MATCHES_ALL)
    private val call = Regex("(?:Regex|Pattern\\.compile)\\(\\s*")
    private val inserted = Regex("\\$\\{[^\\}]*\\}|\\$[A-Za-z_]\\w*")

    /** The pattern text of the string literals joined by "+" that start at [at]. */
    private fun patternAt(source: String, at: Int): String {
        val out = StringBuilder()
        var next = quoted.matchAt(source, at)
        while (next != null) {
            out.append(next.groupValues[1].ifEmpty { next.groupValues[2].replace(Regex("\\\\(.)"), "$1") })
            val plus = Regex("\\s*\\+\\s*").matchAt(source, next.range.last + 1)
            next = plus?.let { quoted.matchAt(source, it.range.last + 1) }
        }
        return inserted.replace(out, "X")
    }

    private fun hasLooseBrace(pattern: String): Boolean {
        var i = 0
        var depth = 0
        while (i < pattern.length) {
            val c = pattern[i]
            when {
                c == '\\' -> {
                    val named = pattern.getOrNull(i + 1) in setOf('p', 'P', 'x') && pattern.getOrNull(i + 2) == '{'
                    i = if (named) pattern.indexOf('}', i) else i + 1
                }
                depth > 0 -> depth += if (c == '[') 1 else if (c == ']') -1 else 0
                c == '[' -> { depth = 1; if (pattern.getOrNull(i + 1) == '^') i++;
                    if (pattern.getOrNull(i + 1) == ']') i++ }
                c == '{' -> i = Regex("\\{\\d+(?:,\\d*)?\\}").matchAt(pattern, i)?.range?.last ?: return true
                c == '}' -> return true
            }
            i++
        }
        return false
    }

    @Test fun noPatternOfTheAppCrashesOnThePhone() {
        val root = File("src/main/java")
        assertTrue("run from app/ module dir", root.isDirectory)
        val bad = root.walkTopDown().filter { it.extension == "kt" }.flatMap { file ->
            val source = file.readText()
            call.findAll(source).map { patternAt(source, it.range.last + 1) }.filter(::hasLooseBrace).map {
                "${file.name}: $it" }
        }.toList()
        assertEquals(emptyList<String>(), bad)
    }

    /** Android 8 knows no "IsHan": one such pattern stopped every check of an answer's sources there (27 Dec 2026). */
    @Test fun aScriptIsNamedInTheWayEveryAndroidUnderstands() {
        val old = File("src/main/java").walkTopDown().filter { it.extension == "kt" }
            .filter { Regex("\\\\[pP]\\{Is").containsMatchIn(it.readText()) }.map { it.name }.toList()
        assertEquals(emptyList<String>(), old)
        assertTrue(Regex("^\\p{sc=Han}\\p{sc=Latin}\\p{sc=Arabic}$").matches("\u6F22a\u0628"))
    }

    @Test fun theRuleItselfKnowsGoodFromBad() {
        listOf("a{2,}", "\\p{L}+", "[^{}]*", "\\{x\\}", "[}]").forEach { assertEquals(it, false, hasLooseBrace(it)) }
        listOf("\\{x}", "a}", "{x").forEach { assertEquals(it, true, hasLooseBrace(it)) }
    }
}
