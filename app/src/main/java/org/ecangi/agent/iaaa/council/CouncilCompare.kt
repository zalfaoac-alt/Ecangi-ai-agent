package org.ecangi.agent.iaaa.council

/** What the members said: an answer, or an honest failure code. Never both. */
internal data class CouncilAnswer(val member: String, val text: String?, val error: String?) {
    val ok get() = text != null
}

/**
 * Plain, checkable comparison of the members' answers. It finds only what can be measured (numbers, shared words);
 * it never claims the answers are right, and "nothing differs" is not proof that they agree.
 */
internal object CouncilCompare {
    enum class Verdict { SINGLE_ANSWER, NO_ANSWER, NUMBERS_DIFFER, NO_DIFFERENCE_FOUND }

    data class Report(val verdict: Verdict, val onlyIn: Map<String, List<String>>, val sharedWordsPercent: Int)

    private val NUMBER = Regex("[0-9٠-٩]+(?:[.,٫][0-9٠-٩]+)*")
    private const val MAX_NUMBERS = 40

    /** Pure: the numbers in [text], digits unified, thousands commas removed, in order of first appearance. */
    fun numbers(text: String): List<String> = NUMBER.findAll(text).map { normalise(it.value) }.distinct().take(MAX_NUMBERS).toList()

    private fun normalise(raw: String): String {
        val latin = raw.map { if (it in '٠'..'٩') ('0' + (it - '٠')) else it }.joinToString("").replace('٫', '.')
        val dotOrComma = latin.lastIndexOfAny(charArrayOf('.', ','))
        val tail = if (dotOrComma >= 0) latin.length - dotOrComma - 1 else -1
        // "1,234" is a thousand separator; "3,5" and "3.5" are decimals.
        return if (latin.contains(',') && tail == 3 && !latin.contains('.')) latin.replace(",", "")
            else latin.replace(',', '.').trimEnd('.')
    }

    private fun words(text: String): Set<String> =
        Regex("[\\p{L}]{3,}").findAll(text.lowercase()).map { it.value }.toSet()

    fun compare(answers: List<CouncilAnswer>): Report {
        val good = answers.filter { it.ok }
        if (good.isEmpty()) return Report(Verdict.NO_ANSWER, emptyMap(), 0)
        if (good.size == 1) return Report(Verdict.SINGLE_ANSWER, emptyMap(), 0)
        val nums = good.associate { it.member to numbers(it.text!!) }
        val everyone = nums.values.reduce { a, b -> a.intersect(b.toSet()).toList() }
        val onlyIn = nums.mapValues { (_, list) -> list.filter { it !in everyone } }.filterValues { it.isNotEmpty() }
        val sets = good.map { words(it.text!!) }
        val union = sets.reduce { a, b -> a + b }
        val common = sets.reduce { a, b -> a.intersect(b) }
        val percent = if (union.isEmpty()) 0 else common.size * 100 / union.size
        return Report(if (onlyIn.isEmpty()) Verdict.NO_DIFFERENCE_FOUND else Verdict.NUMBERS_DIFFER, onlyIn, percent)
    }
}
