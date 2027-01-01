package org.ecangi.agent.cleanv2.components

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** ACC-01, 12 for every screen, also those written later. */
class SpokenTest {
    private fun calls(name: String): List<Pair<String,
        String>> = File("src/main/java").walkTopDown().filter { it.extension == "kt" }
        .flatMap { file -> file.readText().let { text ->
            Regex("(?<![\\w.])(?:$name)\\(").findAll(text).map {
                file.name to text.substring(it.range.last + 1, closing(text, it.range.last)) }
        } }.toList()

    private fun closing(text: String, open: Int): Int {
        var depth = 0
        for (at in open until text.length) when (text[at]) {
            '(' -> depth++
            ')' -> if (--depth == 0) return at
        }
        return text.length
    }

    /** One whose change is null is drawn inside a row that is itself the switch and holds the words. */
    @Test fun everySwitchCarriesItsWords() {
        val silent = calls("Switch|Checkbox|RadioButton|Slider").filterNot { (_, inside) ->
            ".named(" in inside || "onCheckedChange = null" in inside || "onClick = null" in inside }
        assertEquals(emptyList<Any>(), silent)
    }

    /** The two notes that stand under an old answer are read with it, so they are not called out by themselves. */
    @Test fun everyErrorIsReadAloudWhenItAppears() {
        val silent = calls("Text").filter { (_, inside) ->
            Regex("color = [^,]*colorScheme\\.error\\b").containsMatchIn(inside) &&
            "announced()" !in inside && "liveRegion" !in inside }.map { it.second.replace("\n", " ").take(60) }
            // words on red buttons; the notes
            .filterNot { "حذف نهائي" in it || "إفراغ السلة" in it || "label_verification" in it || "حذف الموضوع" in it }
        assertEquals(emptyList<String>(), silent)
    }
}
