package org.ecangi.agent.iaaa.cite

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.text.Normalizer
import java.util.Locale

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

    private val MONTH_NAMES = listOf(
        "january|janvier|يناير|كانون الثاني", "february|fevrier|فبراير|شباط",
        "march|mars|مارس|اذار", "april|avril|ابريل|نيسان", "may|mai|مايو|ايار",
        "june|juin|يونيو|حزيران", "july|juillet|يوليو|تموز", "august|aout|اغسطس|اب",
        "september|septembre|سبتمبر|ايلول", "october|octobre|اكتوبر|تشرين الاول",
        "november|novembre|نوفمبر|تشرين الثاني", "december|decembre|ديسمبر|كانون الاول"
    ).flatMapIndexed { i, names -> names.split('|').map { it to i + 1 } }.toMap()
    private val MONTH = MONTH_NAMES.keys.sortedByDescending(String::length).joinToString("|", transform = Regex::escape)
    private val DATE_DMY = Regex("(?<![\\p{L}\\d])(\\d{1,2})(?:er|st|nd|rd|th)?\\s+(?:of\\s+)?($MONTH)(?!\\p{L})(?:[ ,]+(\\d{4})(?!\\d))?")
    private val DATE_MDY = Regex("(?<!\\p{L})($MONTH)\\s+(\\d{1,2})(?:st|nd|rd|th)?(?![\\p{L}\\d])(?:[ ,]+(\\d{4})(?!\\d))?")
    private val DATE_ISO = Regex("(?<![\\p{L}\\d])(\\d{4})-(\\d{2})-(\\d{2})(?![\\p{L}\\d])")
    private val DATE_MARKS = Regex("\\p{M}+")

    internal data class CalendarDate(val day: Int, val month: Int, val year: Int?) {
        fun supportedBy(other: CalendarDate) =
            day == other.day && month == other.month && (year == null || year == other.year)
    }
    private data class CalendarSpan(val date: CalendarDate, val range: IntRange)
    private fun calendarText(raw: String) = NumberTokens.normalizeDigits(
        DATE_MARKS.replace(Normalizer.normalize(raw, Normalizer.Form.NFD), "")).lowercase(Locale.ROOT)

    private fun calendarSpans(text: String): List<CalendarSpan> {
        fun read(regex: Regex, day: Int, month: Int, year: Int, numericMonth: Boolean = false) =
            regex.findAll(text).mapNotNull { match ->
                val d = match.groupValues[day].toInt()
                val m = if (numericMonth) match.groupValues[month].toInt() else MONTH_NAMES.getValue(match.groupValues[month])
                val y = match.groupValues[year].toIntOrNull()
                // Match only complete valid dates for this narrow veto; do not interpret 03/04 or infer a missing year.
                val valid = runCatching { java.time.LocalDate.of(y ?: 2000, m, d) }.isSuccess
                if (valid) CalendarSpan(CalendarDate(d, m, y), match.range) else null
            }
        return (read(DATE_ISO, 3, 2, 1, true) + read(DATE_DMY, 1, 2, 3) + read(DATE_MDY, 2, 1, 3))
            .sortedBy { it.range.first }.fold(emptyList()) { kept, span ->
                if (kept.lastOrNull()?.range?.last?.let { it >= span.range.first } == true) kept else kept + span
            }
    }

    internal fun dates(text: String): List<CalendarDate> = calendarSpans(calendarText(text)).map { it.date }

    internal fun calendarConflict(claim: List<CalendarDate>, quotes: List<String>): String? {
        if (claim.isEmpty()) return null
        val cited = quotes.flatMap(::dates)
        return if (claim.all { date -> cited.any(date::supportedBy) }) null
        else if (cited.isEmpty()) "date_not_in_quote" else "date_mismatch"
    }

    /** Remove matched dates from the numeric token pool: dates do not lend operands or independent numbers. */
    internal fun withoutDates(raw: String): String {
        val normalized = calendarText(raw)
        val spans = calendarSpans(normalized)
        if (spans.isEmpty()) return raw
        return StringBuilder(normalized).apply {
            spans.asReversed().forEach { replace(it.range.first, it.range.last + 1, " ") }
        }.toString()
    }

    /** Day numbers written as part of a date ("16 September", "26 نوفمبر"). */
    fun dateDays(sentence: String): Set<String> = dates(sentence).map { it.day.toString() }.toSet()

    fun isYearToken(token: String): Boolean = token.toBigDecimalOrNull()?.let { isYear(it) } ?: false

    private fun isYear(v: BigDecimal): Boolean =
        v.stripTrailingZeros().scale() <= 0 && v >= BigDecimal(1800) && v <= BigDecimal(2100)

    // Known units only. Aliases denote the same unit, not a conversion.
    private val UNITS = listOf(
        "percent-point" to "(?:percentage points?|points? de pourcentage|نقط[ةه] مئوي[ةه])",
        "percent" to "(?:%|٪|percent|per cent|pour cent|بالمئ[ةه]|بالمائ[ةه]|في المئ[ةه])",
        "km2" to "(?:km[²2]|km\\^2|square (?:kilometers?|kilometres?)|kilometres? carres?|كيلومتر(?:ات)? مربع[ةه]?)",
        "m2" to "(?:m[²2]|m\\^2|square (?:meters?|metres?)|metres? carres?|متر(?:ات)? مربع[ةه]?)",
        "km" to "(?:km|kilometers?|kilometres?|كيلومتر(?:ات)?|كلم)",
        "cm" to "(?:cm|centimeters?|centimetres?|سنتيمتر(?:ات)?|سم)",
        "mm" to "(?:mm|millimeters?|millimetres?|مليمتر(?:ات)?|ملم)",
        "m" to "(?:m|meters?|metres?|امتار|متر(?:ات)?)",
        "kg" to "(?:kg|kilograms?|kilogrammes?|كيلوغرام(?:ات)?|كغ)",
        "mg" to "(?:mg|milligrams?|milligrammes?|مليغرام(?:ات)?)",
        "g" to "(?:g|grams?|grammes?|غرام(?:ات)?)",
        "kw" to "(?:kw|kilowatts?|كيلوواط)",
        "mw" to "(?:mw|megawatts?|ميغاواط)",
        "w" to "(?:w|watts?|واط)",
        "h" to "(?:h|hours?|heures?|ساعات|ساع[ةه])",
        "min" to "(?:min|minutes?|دقيق[ةه]|دقائق)",
        "s" to "(?:s|seconds?|secondes?|ثاني[ةه]|ثوان)",
        "usd" to "(?:usd|dollars? americains?|dollars?|دولار(?:ات)?)",
        "eur" to "(?:eur|€|euros?|يورو)"
    ).map { (unit, pattern) -> unit to Regex("^\\s*$pattern(?![\\p{L}\\p{N}])") }
    private val PREFIX_UNITS = listOf("usd" to Regex("(?:\\$|USD)\\s*$", RegexOption.IGNORE_CASE),
        "eur" to Regex("(?:€|EUR)\\s*$", RegexOption.IGNORE_CASE))
    private val MARKS = Regex("\\p{M}+")
    private val CLAUSE_END = Regex("[.;!؟،؛?\\n…]|(?<![\\p{L}])(?:but|however|mais|لكن|بل)(?![\\p{L}])")
    private val RANGE_JOIN = Regex("^\\s*(?:[-–—]|to|a|الى)\\s*$")
    private val BOTH_JOIN = Regex("^\\s*(?:and|et|و)\\s*$")
    private val BETWEEN = Regex("(?:\\bbetween|\\bentre|(?<!\\p{L})بين)\\s*$")
    private val NEGATIVE = Regex(
        "(?<![\\p{L}])(?:not(?!\\s+only\\b)|never|pas(?!\\s+seulement\\b)|jamais|لم|لن|ليس|ليست|" +
            "لا(?!\\s+(?:يقل|يتجاوز|يزيد|اكثر|اقل)\\b))(?![\\p{L}])|n['’]t(?![\\p{L}])"
    )
    private val BOUNDS = listOf(
        "at-least" to "(?:at least|no less than|au moins|على الاقل|لا يقل عن|≥|>=)",
        "at-most" to "(?:at most|no more than|up to|au plus|jusqu['’]a|على الاكثر|لا يزيد عن|لا يتجاوز|≤|<=)",
        "below" to "(?:less than|under|below|moins de|اقل من|<)",
        "above" to "(?:more than|over|above|plus de|اكثر من|>)"
    ).map { (form, words) -> form to Regex("(?<![\\p{L}])$words\\s*$") }

    private data class Quantity(val value: String, val unit: String?, val form: String, val negative: Boolean)
    private fun quantities(raw: String): List<Quantity> {
        val text = NumberTokens.normalizeDigits(MARKS.replace(Normalizer.normalize(raw, Normalizer.Form.NFD), ""))
            .lowercase(Locale.ROOT)
        val spans = NumberTokens.positioned(text)
        fun left(index: Int): String {
            val prefix = text.substring(maxOf(0, index - 72), index)
            return prefix.substring(CLAUSE_END.findAll(prefix).lastOrNull()?.range?.last?.plus(1) ?: 0)
        }
        fun unit(span: NumberTokens.Positioned): String? {
            val tail = text.substring(span.end, minOf(span.end + 55, text.length))
            return UNITS.firstOrNull { it.second.containsMatchIn(tail) }?.first
                ?: PREFIX_UNITS.firstOrNull { it.second.containsMatchIn(left(span.start)) }?.first
        }
        val result = mutableListOf<Quantity>()
        var index = 0
        while (index < spans.size) {
            val current = spans[index++]
            val before = left(current.start)
            val next = spans.getOrNull(index)
            val between = next?.let { text.substring(current.end, it.start) }.orEmpty()
            if (next != null && (RANGE_JOIN.matches(between) ||
                    (BETWEEN.containsMatchIn(before) && BOTH_JOIN.matches(between)))) {
                val form = "range:${current.value}:${next.value}"
                val negative = NEGATIVE.containsMatchIn(before)
                val known = unit(next) ?: unit(current)
                result += Quantity(current.value, known, form, negative)
                result += Quantity(next.value, known, form, negative)
                index++
            } else {
                val bound = BOUNDS.firstOrNull { it.second.containsMatchIn(before) }?.first
                result += Quantity(current.value, unit(current), bound ?: "exact", bound == null && NEGATIVE.containsMatchIn(before))
            }
        }
        return result
    }

    /** Veto explicit contradictions tied to the very same figure, before legacy numeric-only fallbacks. */
    internal fun explicitConflict(claim: String, quotes: List<String>): String? {
        if (quotes.isEmpty()) return null
        val claims = quantities(withoutDates(claim))
        if (claims.isEmpty()) return null
        val cited = quotes.map(::withoutDates).flatMap(::quantities).groupBy { it.value }
        for (quantity in claims) {
            val sameValue = cited[quantity.value] ?: continue
            val units = if (quantity.unit == null || sameValue.none { it.unit != null }) sameValue
                else sameValue.filter { it.unit == quantity.unit }
            if (units.isEmpty()) return "unit_mismatch"
            val forms = units.filter { it.form == quantity.form }
            if (forms.isEmpty()) return "range_mismatch"
            if (forms.none { it.negative == quantity.negative }) return "quote_negates_claim"
        }
        return null
    }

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
