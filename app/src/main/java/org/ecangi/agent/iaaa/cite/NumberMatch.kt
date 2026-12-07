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
        // C5.5: signed: -5.3 rounds to -5, never to 5.
        return value.setScale(digits, RoundingMode.HALF_UP).compareTo(shown) == 0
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
        // C5.5 (AUD-02): operands the sentence itself names (two or more quoted figures it repeats) are the operands.
        val named = NumberTokens.extract(sentence).filter { it != shown }.mapNotNull { it.toBigDecimalOrNull() }
            .filter { v -> !isYear(v) && values.any { it.compareTo(v) == 0 } }
        val operands = (if (named.size >= 2) named else values).filter { it.signum() != 0 && !isYear(it) }.distinct().take(MAX_OPERANDS)
        val hundred = BigDecimal(100)
        // C5.5: a calculation counts only when the sentence states that operation (a difference, a total, a ratio or
        // a percentage); a figure that merely equals some combination of two quoted numbers stays unverified.
        // A percentage in the sentence is only a percentage calculation; a plain figure is never one.
        val said = operations(sentence).let { ops -> if (isPercent(shown, sentence)) ops.intersect(setOf(Op.PERCENT)) else ops - Op.PERCENT }
        if (said.isEmpty()) return null
        // A change (rise, fall, more, less) is relative change; otherwise a percentage is a share. Its direction binds
        // the sign: "grew 25%" needs a rise, "fell 20%" a fall; a figure written with its sign must match it exactly.
        val change = DIFFERENCE.containsMatchIn(sentence)
        val dir = ClaimEvidence.direction(sentence)
        fun signed(v: BigDecimal): BigDecimal? = when {
            target.signum() < 0 -> v
            dir > 0 -> v.takeIf { it.signum() > 0 }
            dir < 0 -> v.takeIf { it.signum() < 0 }?.negate()
            else -> v.abs()
        }
        for (i in operands.indices) for (j in operands.indices) {
            if (i == j) continue
            val a = operands[i]
            val b = operands[j]
            val candidates = buildList {
                if (Op.DIFFERENCE in said) signed(a.subtract(b))?.let { add(it) }
                if (Op.SUM in said) add(a.add(b))
                if (Op.RATIO in said) add(a.divide(b, MC))
                if (Op.PERCENT in said) {
                    if (change) signed(a.subtract(b).divide(b, MC).multiply(hundred))?.let { add(it) }
                    else add(a.divide(b, MC).multiply(hundred))
                }
            }
            for (c in candidates) for (m in scales)
                if (roundsTo(c.divide(m, MC), target)) return Kind.CALCULATED
        }
        return null
    }

    private enum class Op { DIFFERENCE, SUM, RATIO, PERCENT }

    private val DIFFERENCE = Regex("(?i)\\b(?:increase[ds]?|decrease[ds]?|rose|rise|risen|fell|fall|fallen|grew|grow[ns]?|growth|" +
        "dropp?ed|drop|decline[ds]?|gain(?:ed)?|loss|lost|more|less|fewer|higher|lower|larger|bigger|smaller|greater|" +
        "difference|gap|change[ds]?|up|down|hausse|baisse|augment\\w*|diminu\\w*|écart|ecart|plus|moins|aumento|" +
        "subió|bajó|diferencia|más|menos|anstieg|gestiegen|gesunken|differenz|unterschied|mehr|weniger|aumentat\\w*|" +
        "diminuit\\w*|differenza|рост|снижение|больше|меньше|разница|artış|düşüş|fark)\\b|زياد|ارتفع|ارتفاع|انخفض|" +
        "انخفاض|تراجع|فرق|الفارق|أكثر|اكثر|أقل|اقل|نمو|增长|下降|增加|减少|差|増加|減少|증가|감소|बढ़|घट|افزایش|کاهش")
    private val SUM = Regex("(?i)\\b(?:total|totals|combined|sum|together|altogether|overall|ensemble|cumul\\w*|suma|" +
        "insgesamt|zusammen|summe|totale|complessiv\\w*|всего|итого|toplam)\\b|مجموع|إجمالي|اجمالي|معا|总计|合计|合計|" +
        "총|कुल|مجموعا|جمعا")
    private val RATIO = Regex("(?i)\\b(?:times|fold|ratio|twice|thrice|fois|veces|mal|volte|vezes|раза?|kat)\\b|" +
        "\\d\\s*[x×]\\b|مرة|مرات|أضعاف|اضعاف|ضعف|倍|배|गुना|برابر")
    private val PERCENT = Regex("(?i)%|٪|\\b(?:percent|per cent|pourcent|por ciento|prozent|per cento|por cento|" +
        "процент\\w*|yüzde)\\b|بالمئة|بالمائة|في المئة|في المائة|المئة|百分|퍼센트|प्रतिशत|درصد")

    private val FIGURE = Regex("(?<![\\p{L}\\p{N}])[-\u2212+]?\\d+(?:[.,]\\d+)*")
    private val PERCENT_AFTER = Regex("(?i)^\\s*(?:%|٪|percent|per cent|pourcent|por ciento|prozent|per cento|por cento|" +
        "процент|yüzde|بالمئة|بالمائة|في المئة|في المائة)")

    /** [shown] is written as a percentage in [sentence]. */
    private fun isPercent(shown: String, sentence: String): Boolean {
        val text = NumberTokens.normalizeDigits(sentence)
        return FIGURE.findAll(text).any { m ->
            NumberTokens.canonical(m.value) == shown && PERCENT_AFTER.containsMatchIn(text.substring(m.range.last + 1))
        }
    }

    private fun operations(sentence: String): Set<Op> = buildSet {
        if (DIFFERENCE.containsMatchIn(sentence)) add(Op.DIFFERENCE)
        if (SUM.containsMatchIn(sentence)) add(Op.SUM)
        if (RATIO.containsMatchIn(sentence)) add(Op.RATIO)
        if (PERCENT.containsMatchIn(sentence)) add(Op.PERCENT)
    }
}
