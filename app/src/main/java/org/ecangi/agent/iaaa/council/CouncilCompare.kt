package org.ecangi.agent.iaaa.council

/** What the members said: an answer, or an honest failure code. Never both. */
internal data class CouncilAnswer(val member: String, val text: String?, val error: String?,
                                  val truncated: Boolean = false, val fullLength: Int = 0,
                                  val providerCut: Boolean = false) {
    val ok get() = text != null

    /** Cuts further to fit the tool-output limit, keeping the true full length so the cut is always reported. */
    fun cutTo(limit: Int): CouncilAnswer =
        if (text == null || text.length <= limit) this
        else copy(text = CouncilText.cut(text, limit), truncated = true,
            fullLength = maxOf(fullLength, text.length))
}

/**
 * Plain, checkable comparison of the members' answers. It finds only what can be measured (numbers, shared words);
 * it never claims the answers are right, and "nothing differs" is not proof that they agree.
 */
internal object CouncilCompare {
    enum class Verdict { SINGLE_ANSWER, NO_ANSWER, NUMBERS_DIFFER, UNITS_DIFFER, NO_DIFFERENCE_FOUND, NO_DIFFERENCE_IN_CUT_ANSWERS }

    data class Report(
        val verdict: Verdict,
        val onlyIn: Map<String, List<String>>,
        val sharedWordsPercent: Int,
        /** What this comparison could not do for these particular answers; always shown to the owner. */
        val limits: List<String> = emptyList()
    )

    private const val DIGIT = "0-9٠-٩۰-۹"

    // A sign counts only when it does not follow a letter or digit ("2020-2021" is two numbers, "-5" is minus five).
    private val NUMBER = Regex("(?<![\\p{L}\\p{N}])([-−])?([$DIGIT]+(?:[.,٫٬][$DIGIT]+)*)(?:\\s?(\\p{L}+))?")
    private const val MAX_NUMBERS = 40
    private val AMBIGUOUS = Regex("(?<![$DIGIT])[1-9١-٩۱-۹][$DIGIT]{0,2}[.,٫٬][$DIGIT]{3}(?![$DIGIT])")

    /** Pure: numbers in [text] with sign, digits unified, thousand separators removed, in order of appearance. */
    fun numbers(text: String): List<String> = numbersWithUnits(text).map { it.first }.distinct().take(MAX_NUMBERS)

    /** Pure: each number with the word right after it ("5 kg" -> 5 to "kg"), so "2 kg, 5 m" differs from "5 kg, 2 m". */
    fun numbersWithUnits(text: String): List<Pair<String, String>> = NUMBER.findAll(text).map { m ->
        val sign = if (m.groupValues[1].isNotEmpty()) "-" else ""
        (sign + normalise(m.groupValues[2])) to m.groupValues[3].lowercase()
    }.take(MAX_NUMBERS).toList()

    /**
     * One spelling per value. Both separators present: the last one is the decimal mark ("1,234.56" and "1.234,56" are
     * 1234.56). One kind repeated, in groups of three: thousands. A single separator before exactly three digits is
     * ambiguous ("1,234" is read as a thousand, "1.234" as a decimal) and is disclosed in the limits; "0,125" is a decimal.
     */
    private fun normalise(raw: String): String {
        val latin = raw.map { when (it) { in '٠'..'٩' -> '0' + (it - '٠'); in '۰'..'۹' -> '0' + (it - '۰'); else -> it } }
            .joinToString("").replace('٫', '.').replace('٬', ',')
        val seps = latin.filter { it == '.' || it == ',' }
        if (seps.isEmpty()) return latin
        val last = latin.last { it == '.' || it == ',' }
        val other = if (last == '.') ',' else '.'
        if (other in latin) return latin.replace(other.toString(), "").replace(',', '.')
        val groups = latin.split(last)
        val grouped = groups.drop(1).all { it.length == 3 } && groups.first().length in 1..3 && !groups.first().startsWith("0")
        return when {
            seps.length > 1 -> if (grouped) latin.replace(last.toString(), "") else latin
            grouped && last == ',' -> latin.replace(",", "")
            else -> latin.replace(',', '.')
        }
    }

    /** What this comparison cannot do for these particular answers; always disclosed. */
    private fun limitsOf(good: List<CouncilAnswer>): List<String> = buildList {
        val texts = good.mapNotNull { it.text }
        if (texts.any { AMBIGUOUS.containsMatchIn(it) }) add("AMBIGUOUS_SEPARATOR")
        if (texts.any { NUMBER.findAll(it).count() > MAX_NUMBERS }) add("MORE_THAN_40_NUMBERS")
        if (good.any { it.truncated || it.providerCut }) add("COMPARED_ON_CUT_ANSWER")
        add("WORD_NUMBERS_FRACTIONS_DATES_NOT_COMPARED")
    }

    /**
     * A shared number must be followed by the same words, the same number of times, in every answer: "2 kg and 2 m"
     * is not "2 kg", and a number that lost its unit is not the same number.
     */
    private fun unitsAgree(perMember: List<Map<String, List<String>>>): Boolean = perMember.indices.all { i ->
        (i + 1 until perMember.size).all { j ->
            perMember[i].keys.intersect(perMember[j].keys).all { n ->
                perMember[i].getValue(n).sorted() == perMember[j].getValue(n).sorted()
            }
        }
    }

    private fun words(text: String): Set<String> =
        Regex("[\\p{L}]{3,}").findAll(text.lowercase()).map { it.value }.toSet()

    fun compare(answers: List<CouncilAnswer>): Report {
        val good = answers.filter { it.ok }
        val limits = limitsOf(good)
        if (good.isEmpty()) return Report(Verdict.NO_ANSWER, emptyMap(), 0, limits)
        if (good.size == 1) return Report(Verdict.SINGLE_ANSWER, emptyMap(), 0, limits)
        val nums = good.associate { it.member to numbers(it.text!!) }
        val everyone = nums.values.reduce { a, b -> a.intersect(b.toSet()).toList() }
        val onlyIn = nums.mapValues { (_, list) -> list.filter { it !in everyone } }.filterValues { it.isNotEmpty() }
        val sets = good.map { words(it.text!!) }
        val union = sets.reduce { a, b -> a + b }
        val common = sets.reduce { a, b -> a.intersect(b) }
        val withWords = good.map { g -> numbersWithUnits(g.text!!).groupBy({ it.first }, { it.second }) }
        val unitsAgree = unitsAgree(withWords.map { m -> m.mapValues { e -> e.value.filter { w -> w.isNotEmpty() } }
            .filterValues { it.isNotEmpty() } })
        val gap = withWords.indices.any { i -> withWords.indices.any { j -> withWords[i].keys.intersect(withWords[j].keys).any { n ->
            withWords[i].getValue(n).any { it.isNotEmpty() } && withWords[j].getValue(n).all { it.isEmpty() } } } }
        val percent = if (union.isEmpty()) 0 else common.size * 100 / union.size
        val partial = good.any { it.truncated || it.providerCut }
        val verdict = when {
            onlyIn.isNotEmpty() -> Verdict.NUMBERS_DIFFER
            !unitsAgree -> Verdict.UNITS_DIFFER   // same numbers on different words: may be only a language difference
            partial -> Verdict.NO_DIFFERENCE_IN_CUT_ANSWERS
            else -> Verdict.NO_DIFFERENCE_FOUND
        }
        return Report(verdict, onlyIn, percent, if (gap) limits + "NUMBER_WITHOUT_ITS_UNIT_IN_ONE_ANSWER" else limits)
    }
}
