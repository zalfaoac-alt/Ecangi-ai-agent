package org.ecangi.agent.cleanv2

import java.util.Locale

/**
 * One dictionary for every screen text (LNG): the Arabic sentence is the key, English and French stand beside it in
 * `resources/eagle_words.tsv`. A screen shows one language only, the one chosen in Eagle.
 */
internal object UiWords {
    private const val FILE = "/eagle_words.tsv"
    private const val HOLE = "%s"

    /** Arabic text to (English, French). */
    val table: Map<String, Pair<String, String>> by lazy {
        val stream = checkNotNull(UiWords::class.java.getResourceAsStream(FILE)) { "$FILE is missing" }
        stream.bufferedReader(Charsets.UTF_8).useLines { rows -> read(rows) }
    }

    fun read(rows: Sequence<String>): Map<String, Pair<String, String>> = rows.filter { it.isNotEmpty() }.associate { row ->
        val (arabic, english, french) = row.split('\t').also { require(it.size == 3) { "bad row: $row" } }
            .map { it.replace("\\n", "\n") }
        arabic to (english to french)
    }

    /** A text that is not in the dictionary stays as written, so nothing ever disappears from a screen. */
    fun translate(arabic: String, language: String): String = when (language) {
        "ar" -> arabic
        "fr" -> table[arabic]?.second ?: arabic
        else -> table[arabic]?.first ?: arabic
    }

    /** Puts each value in its place; a value that itself contains "%s" is never read as a place. */
    fun fill(text: String, values: List<Any?>): String {
        val parts = text.split(HOLE)
        return buildString {
            parts.forEachIndexed { index, part ->
                append(part)
                if (index < parts.lastIndex) append(values.getOrNull(index)?.toString().orEmpty())
            }
        }
    }
}

/** The same dictionary where the caller already knows whether the screen is Arabic; French has its own words too. */
internal fun words(arabic: Boolean, text: String, vararg values: Any?): String =
    UiWords.fill(UiWords.translate(text, if (arabic) "ar" else latinLanguage()), values.asList())

/** The words beside an Arabic text on a screen that is not Arabic: French from the dictionary, otherwise [english]. */
internal fun latin(arabic: String, english: String): String =
    if (latinLanguage() == "fr") UiWords.table[arabic]?.second ?: english else english

private fun latinLanguage() = if (Locale.getDefault().language == "fr") "fr" else "en"

/** The screen text in Eagle's chosen language, with its values filled in. */
internal fun tr(arabic: String, vararg values: Any?): String =
    UiWords.fill(UiWords.translate(arabic, Locale.getDefault().language), values.asList())
