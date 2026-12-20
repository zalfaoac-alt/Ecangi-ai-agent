package org.ecangi.agent.iaaa.council

/** What the members said: an answer, or an honest failure code. Never both. */
internal data class CouncilAnswer(val member: String, val text: String?, val error: String?,
                                  val truncated: Boolean = false, val fullLength: Int = 0,
                                  val providerCut: Boolean = false) {
    val ok get() = text != null

    /** Cuts further to fit the tool-output limit, keeping the true full length so the cut is always reported. */
    fun cutTo(limit: Int): CouncilAnswer =
        if (text == null || text.length <= limit) this
        else copy(text = text.take(limit), truncated = true, fullLength = maxOf(fullLength, text.length))
}

/**
 * Plain, checkable comparison of the members' answers. It finds only what can be measured (numbers, shared words);
 * it never claims the answers are right, and "nothing differs" is not proof that they agree.
 */
internal object CouncilCompare {
    enum class Verdict { SINGLE_ANSWER, NO_ANSWER, NUMBERS_DIFFER, UNITS_DIFFER, NO_DIFFERENCE_FOUND }

    data class Report(
        val verdict: Verdict,
        val onlyIn: Map<String, List<String>>,
        val sharedWordsPercent: Int,
        /** What this comparison could not do for these particular answers; always shown to the owner. */
        val limits: List<String> = emptyList()
    )

    // A sign counts only when it does not follow a letter or digit ("2020-2021" is two numbers, "-5" is minus five).
    private val NUMBER = Regex("(?<![\\p{L}\\p{N}])([-−])?([0-9٠-٩]+(?:[.,٫٬][0-9٠-٩]+)*)(?:\\s?(\\p{L}+))?")
    private const val MAX_NUMBERS = 40
    private val AMBIGUOUS = Regex("(?<![0-9٠-٩])[0-9٠-٩]{1,3}[.,٫٬][0-9٠-٩]{3}(?![0-9٠-٩])")

    /** Pure: the numbers in [text] with sign, digits unified, thousand separators removed, in order of first appearance. */
    fun numbers(text: String): List<String> = numbersWithUnits(text).map { it.first }.distinct().take(MAX_NUMBERS)

    /** Pure: each number with the word right after it ("5 kg" -> 5 to "kg"), so "2 kg and 5 m" differs from "5 kg and 2 m". */
    fun numbersWithUnits(text: String): List<Pair<String, String>> = NUMBER.findAll(text).map { m ->
        val sign = if (m.groupValues[1].isNotEmpty()) "-" else ""
        (sign + normalise(m.groupValues[2])) to m.groupValues[3].lowercase()
    }.take(MAX_NUMBERS).toList()

    private fun normalise(raw: String): String {
        val latin = raw.map { if (it in '٠'..'٩') ('0' + (it - '٠')) else it }.joinToString("")
            .replace('٫', '.').replace('٬', ',')
        // "1,234" and "1,234,567" are thousand separators; "3,5" and "3.5" are decimals.
        return if (Regex("\\d{1,3}(,\\d{3})+").matches(latin)) latin.replace(",", "") else latin.replace(',', '.')
    }

    /** Separator ambiguity ("1.234": one thousand two hundred thirty-four, or 1.234?) and numbers beyond the first 40. */
    private fun limitsOf(good: List<CouncilAnswer>): List<String> = buildList {
        val texts = good.map { it.text!! }
        if (texts.any { AMBIGUOUS.containsMatchIn(it) }) add("AMBIGUOUS_SEPARATOR")
        if (texts.any { NUMBER.findAll(it).count() > MAX_NUMBERS }) add("MORE_THAN_40_NUMBERS")
        add("WORD_NUMBERS_FRACTIONS_DATES_NOT_COMPARED")
    }

    /** A shared number whose following words are completely different in two answers is not "the same number". */
    private fun unitsAgree(perMember: List<Map<String, Set<String>>>): Boolean = perMember.indices.all { i ->
        (i + 1 until perMember.size).all { j ->
            perMember[i].keys.intersect(perMember[j].keys).all { n -> perMember[i].getValue(n).intersect(perMember[j].getValue(n)).isNotEmpty() }
        }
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
        val unitsAgree = unitsAgree(good.map { g -> numbersWithUnits(g.text!!).filter { it.second.isNotEmpty() }
            .groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() } })
        val percent = if (union.isEmpty()) 0 else common.size * 100 / union.size
        val verdict = when {
            onlyIn.isNotEmpty() -> Verdict.NUMBERS_DIFFER
            !unitsAgree -> Verdict.UNITS_DIFFER   // same numbers on different words: may be only a language difference
            else -> Verdict.NO_DIFFERENCE_FOUND
        }
        return Report(verdict, onlyIn, percent, limitsOf(good))
    }
}
