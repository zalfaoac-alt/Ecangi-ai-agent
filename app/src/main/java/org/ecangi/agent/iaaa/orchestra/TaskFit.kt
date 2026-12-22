package org.ecangi.agent.iaaa.orchestra

import kotlin.math.ln

/**
 * How well a tool's own name and description cover what a step needs, 0..1. No list of topics or phrases: a word
 * counts for more the fewer tools in this search use it, so common words decide nothing by themselves.
 */
internal object TaskFit {
    private const val IN_DESCRIPTION = 0.6
    private const val LONG_WORD = 4
    private const val HALF = 0.5
    private const val RANK_TOP = 0.65
    private const val RANK_STEP = 0.05
    private const val RANK_FLOOR = 0.35
    private val WORD = Regex("[a-z0-9]+")
    private val CAMEL = Regex("(?<=[a-z])(?=[A-Z])")
    private val ENDINGS = listOf("ing", "ed", "es", "s", "e")
    private const val MIN_STEM = 3

    fun score(need: String, pool: List<ToolOption>): Map<ToolOption, Double> {
        val names = pool.associateWith { words(it.title) }
        val texts = pool.associateWith { words(it.description) }
        // Short words ("the", "for", but also "pdf", "sms") say something only when a tool is named after them.
        val wanted = words(need).filter { w -> w.length >= LONG_WORD || names.values.any { w in it } }
            .map(::stem).toSet()
        val stemNames = names.mapValues { (_, v) -> v.map(::stem).toSet() }
        val stemTexts = texts.mapValues { (_, v) -> v.map(::stem).toSet() }
        val weight = wanted.associateWith { w ->
            // A word no tool uses is as telling as the rarest one that is used, not more: a small search stays fair.
            val users = pool.count { w in stemNames.getValue(it) || w in stemTexts.getValue(it) }.coerceAtLeast(1)
            // Every word keeps a base value: the action itself ("translate") is shared by exactly the right tools.
            1 + ln(1 + (pool.size - users + HALF) / (users + HALF))
        }
        val total = weight.values.sum()
        return pool.associateWith { option ->
            val covered = wanted.sumOf { w ->
                when (w) {
                    in stemNames.getValue(option) -> weight.getValue(w)
                    in stemTexts.getValue(option) -> weight.getValue(w) * IN_DESCRIPTION
                    else -> 0.0
                }
            }
            maxOf(if (total > 0) covered / total else 0.0, ranked(option.providerRank))
        }
    }

    /** A provider that searches by meaning already compared the need with the tool; its order is evidence too. */
    private fun ranked(place: Int?): Double =
        if (place == null) 0.0 else maxOf(RANK_FLOOR, RANK_TOP - RANK_STEP * place)

    private fun words(text: String): Set<String> =
        WORD.findAll(CAMEL.replace(text, " ").lowercase(java.util.Locale.ROOT)).map { it.value }.toSet()

    private fun stem(word: String): String {
        val ending = ENDINGS.firstOrNull { word.endsWith(it) && word.length - it.length >= MIN_STEM }
        return word.removeSuffix(ending.orEmpty())
    }
}
