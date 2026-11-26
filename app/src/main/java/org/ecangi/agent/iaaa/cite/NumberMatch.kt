package org.ecangi.agent.iaaa.cite

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/**
 * W2: deterministic links between a number shown in an answer and the numbers of its verified quotes.
 * EXACT: the same number. ROUNDED: the quoted value rounded to the shown precision, optionally in a scale
 * word written in the same sentence ("5.9 million" from 5,897,467). CALCULATED: the difference, sum,
 * ratio or percentage of two different quoted numbers, rounded to the shown precision ("4.3 times").
 * Years are never used as operands, and short numbers are never treated as calculations, so a figure
 * the sources do not contain still stays unverified.
 */
object NumberMatch {
    enum class Kind { EXACT, ROUNDED, CALCULATED }

    private val SCALE_WORDS = listOf(
        Regex("(?i)\\b(thousand|thousands|mille|milliers?)\\b|(?:ألف|آلاف)") to BigDecimal("1000"),
        Regex("(?i)\\b(million|millions|mn)\\b|(?:مليون|ملايين)") to BigDecimal("1000000"),
        Regex("(?i)\\b(billion|billions|bn|milliard|milliards)\\b|(?:مليار|مليارات)") to BigDecimal("1000000000"),
        Regex("(?i)\\b(trillion|trillions)\\b|(?:تريليون)") to BigDecimal("1000000000000")
    )
    private const val MAX_OPERANDS = 30
    private val MC = MathContext(20)

    fun scales(sentence: String): List<BigDecimal> =
        listOf(BigDecimal.ONE) + SCALE_WORDS.filter { it.first.containsMatchIn(sentence) }.map { it.second }

    /**
     * A year, or a figure of at least 3 significant digits: if it is written in the cited page itself (not
     * only in the quote) it is accepted, because such a figure does not appear in a page by chance.
     * Small numbers (counts, days) must be in the quote.
     */
    fun isContextFigure(token: String): Boolean {
        val v = token.toBigDecimalOrNull() ?: return false
        return isYear(v) || precision(v) >= 3
    }

    private val MONTHS = Regex("(?i)\\b(\\d{1,2})(?:er|st|nd|rd|th)?\\s+(?:of\\s+)?(?:" +
        "january|february|march|april|may|june|july|august|september|october|november|december|" +
        "janvier|février|fevrier|mars|avril|mai|juin|juillet|août|aout|septembre|octobre|novembre|décembre|decembre|" +
        "يناير|فبراير|مارس|أبريل|ابريل|مايو|يونيو|يوليو|أغسطس|اغسطس|سبتمبر|أكتوبر|اكتوبر|نوفمبر|ديسمبر|" +
        "كانون|شباط|آذار|اذار|نيسان|أيار|ايار|حزيران|تموز|آب|أيلول|ايلول|تشرين)")

    /** Day numbers written as part of a date ("16 September", "26 نوفمبر"). */
    fun dateDays(sentence: String): Set<String> =
        MONTHS.findAll(NumberTokens.normalizeDigits(sentence)).mapNotNull { NumberTokens.canonical(it.groupValues[1]) }.toSet()

    fun isYearToken(token: String): Boolean = token.toBigDecimalOrNull()?.let { isYear(it) } ?: false

    private fun isYear(v: BigDecimal): Boolean =
        v.stripTrailingZeros().scale() <= 0 && v >= BigDecimal(1800) && v <= BigDecimal(2100)

    private fun precision(v: BigDecimal): Int = v.stripTrailingZeros().precision()

    private fun roundsTo(value: BigDecimal, shown: BigDecimal): Boolean {
        val digits = maxOf(0, shown.stripTrailingZeros().scale())
        return value.abs().setScale(digits, RoundingMode.HALF_UP).compareTo(shown) == 0
    }

    /**
     * [minCalcPrecision]: significant digits a shown number needs before it may be a calculation
     * (2 for a sentence with its own citations, 3 when the operands come from every quote of the answer).
     */
    fun match(shown: String, sentence: String, quoted: Set<String>, minCalcPrecision: Int): Kind? {
        if (shown in quoted) return Kind.EXACT
        val target = shown.toBigDecimalOrNull() ?: return null
        val values = quoted.mapNotNull { it.toBigDecimalOrNull() }
        val scales = scales(sentence)
        val shownDigits = maxOf(0, target.stripTrailingZeros().scale())
        for (q in values) for (m in scales) {
            val v = q.divide(m, MC)
            val finer = v.stripTrailingZeros().scale() > shownDigits
            val meaningful = m > BigDecimal.ONE || (precision(target) >= 2 && !isYear(target))
            if (finer && meaningful && roundsTo(v, target)) return Kind.ROUNDED
        }
        if (precision(target) < minCalcPrecision || isYear(target)) return null
        val operands = values.filter { it.signum() != 0 && !isYear(it) }.distinct().take(MAX_OPERANDS)
        val hundred = BigDecimal(100)
        for (i in operands.indices) for (j in operands.indices) {
            if (i == j) continue
            val a = operands[i]
            val b = operands[j]
            val candidates = listOf(a.subtract(b), a.add(b), a.divide(b, MC), a.divide(b, MC).multiply(hundred),
                a.subtract(b).divide(b, MC).multiply(hundred))
            for (c in candidates) for (m in scales)
                if (roundsTo(c.divide(m, MC), target)) return Kind.CALCULATED
        }
        return null
    }
}
