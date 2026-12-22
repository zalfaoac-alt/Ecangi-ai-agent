package org.ecangi.agent.iaaa.orchestra

import kotlin.math.ln

/**
 * How well a tool's own name and description cover what a step needs. No list of topics or phrases: a word counts for
 * more the fewer tools in this search use it, so common words decide nothing by themselves.
 *
 * A provider's own order is only a hint. It never makes a tool "the right one": a search returns something even when
 * nothing fits.
 */
internal object TaskFit {
    /** [cover] 0..1 of the need; [action] = the tool names or describes the action itself, the need's first word. */
    class Fit(val cover: Double, val action: Boolean)

    private const val IN_DESCRIPTION = 0.6
    private const val LONG_WORD = 4
    private const val HALF = 0.5
    private val WORD = Regex("[a-z0-9]+")
    private val CAMEL = Regex("(?<=[a-z])(?=[A-Z])")
    private val ENDINGS = listOf("ing", "ed", "es", "s", "e")
    private const val MIN_STEM = 3

    fun score(need: String, pool: List<ToolOption>): Map<ToolOption, Fit> {
        val names = pool.associateWith { words(it.title) }
        // Short words ("the", "for", but also "pdf", "sms") say something only when a tool is named after them.
        val wanted = words(need).filter { w -> w.length >= LONG_WORD || names.values.any { w in it } }
            .map(::stem).toSet()
        val action = words(need).firstOrNull()?.let(::stem)
        val stemNames = names.mapValues { (_, v) -> v.map(::stem).toSet() }
        val stemTexts = pool.associateWith { words(it.description).map(::stem).toSet() }
        val weight = wanted.associateWith { w ->
            // A word no tool uses is as telling as the rarest one that is used, not more: a small search stays fair.
            val users = pool.count { w in stemNames.getValue(it) || w in stemTexts.getValue(it) }.coerceAtLeast(1)
            // Every word keeps a base value: the action itself ("translate") is shared by exactly the right tools.
            1 + ln(1 + (pool.size - users + HALF) / (users + HALF))
        }
        val total = weight.values.sum()
        return pool.associateWith { option ->
            val name = stemNames.getValue(option)
            val text = stemTexts.getValue(option)
            val covered = wanted.sumOf { w ->
                when (w) {
                    in name -> weight.getValue(w)
                    in text -> weight.getValue(w) * IN_DESCRIPTION
                    else -> 0.0
                }
            }
            Fit(if (total > 0) covered / total else 0.0, action != null && (action in name || action in text))
        }
    }

    private fun words(text: String): Set<String> =
        WORD.findAll(CAMEL.replace(text, " ").lowercase(java.util.Locale.ROOT)).map { it.value }.toSet()

    private fun stem(word: String): String {
        val ending = ENDINGS.firstOrNull { word.endsWith(it) && word.length - it.length >= MIN_STEM }
        return word.removeSuffix(ending.orEmpty())
    }
}
