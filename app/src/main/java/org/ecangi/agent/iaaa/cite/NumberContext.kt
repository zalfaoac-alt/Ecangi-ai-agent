package org.ecangi.agent.iaaa.cite

import java.math.BigDecimal

/**
 * C5.5 (AUD-02): a figure is the same evidence only with the same context. For each figure of a sentence, the quotes
 * must not give that same number only with another unit or currency, another magnitude (million versus billion),
 * another period (per month versus per year), another year (when the quote dates several figures) or another named
 * entity (when the quote names several). Language-independent where possible: positions of years and names decide
 * association; unit, scale and period words are recognised in the main languages, and an unrecognised word adds no
 * veto (other checks and the positive support still apply). Texts are lower-cased by the caller except for [names].
 */
internal object NumberContext {
    data class Figure(val value: String, val scale: BigDecimal?, val unit: String?, val period: String?, val start: Int)

    private val OCCURRENCE = Regex("(?<![\\p{L}\\p{N}.,])[-−+]?\\d+(?:[.,]\\d+)*(?:[   ]\\d{3}(?!\\d))*")
    // Largest first, so "mil millones" is a billion and not a thousand.
    private val SCALE = listOf(
        Regex("^\\s*(?:trillion|trillions|تريليون|billones|billionen|trilioni|триллион\\p{L}*|trilyon)(?![\\p{L}])") to BigDecimal("1e12"),
        Regex("^\\s*(?:billion|billions|bn|milliard|milliards|مليار|مليارات|mil millones|milliarden|miliardi|bilhões|миллиард\\p{L}*|milyar)(?![\\p{L}])") to BigDecimal("1e9"),
        Regex("^\\s*(?:million|millions|mn|مليون|ملايين|millones|millón|millionen|milioni|milhões|милли\\p{L}*|milyon)(?![\\p{L}])") to BigDecimal("1e6"),
        Regex("^\\s*(?:thousand|thousands|mille|milliers|ألف|آلاف|alf|mil|tausend|тысяч\\p{L}*|bin)(?![\\p{L}])") to BigDecimal("1e3"))
    private val UNIT = Regex("^\\s*(?:\\p{L}+\\s+)?(%|٪|percentage points?|points? de pourcentage|pp|نقطة مئوية|نقاط مئوية|percent|" +
        "per cent|pourcent|بالمئة|بالمائة|في المئة|في المائة|usd|us\\$|dollars?|دولار\\p{L}*|eur|euros?|يورو|€|£|gbp|" +
        "pounds?|sterling|¥|jpy|yen|cny|yuan|rmb|lbp|l\\.l|ل\\.ل|ليرة|ليرات|km|kg|tonnes?|tons?|mw|gw|kwh)(?![\\p{L}])")
    // A qualified pound is not necessarily GBP. Match the explicit Lebanese currency before the generic unit.
    private val LEBANESE_POUND = Regex("^\\s*(?:lebanese\\s+pounds?|livres?\\s+libanaises?)(?![\\p{L}])")
    private val UNIT_BEFORE = Regex("(\\$|us\\$|€|£|¥|usd|eur|gbp|lbp)\\s*$")
    private val PERIODS = listOf(
        "month" to Regex("(?<![\\p{L}])(?:per month|a month|monthly|/month|par mois|mensuel\\p{L}*|شهري\\p{L}*|في الشهر|al mes|" +
            "mensual\\p{L}*|pro monat|monatlich|al mese|mensil\\p{L}*|por mês|в месяц|ежемесячн\\p{L}*|aylık)(?![\\p{L}])"),
        "year" to Regex("(?<![\\p{L}])(?:per year|a year|annual|annually|yearly|/year|par an|annuel\\p{L}*|سنوي\\p{L}*|في السنة|" +
            "al año|anual\\p{L}*|pro jahr|jährlich|all'anno|annu\\p{L}*|por ano|в год|ежегодн\\p{L}*|yıllık)(?![\\p{L}])"),
        "day" to Regex("(?<![\\p{L}])(?:per day|a day|daily|/day|par jour|quotidien\\p{L}*|يومي\\p{L}*|في اليوم|al día|diari\\p{L}*|" +
            "pro tag|täglich|al giorno|por dia|в день|ежедневн\\p{L}*|günlük)(?![\\p{L}])"),
        "week" to Regex("(?<![\\p{L}])(?:per week|a week|weekly|/week|par semaine|hebdomadaire\\p{L}*|أسبوعي\\p{L}*|اسبوعي\\p{L}*|" +
            "a la semana|semanal\\p{L}*|pro woche|wöchentlich|alla settimana|por semana|в неделю|haftalık)(?![\\p{L}])"))
    private val NAME = Regex("[A-Z][\\p{L}&.-]+")

    private fun unitCode(u: String): String = when (u) {
        "%", "٪", "percent", "per cent", "pourcent", "بالمئة", "بالمائة", "في المئة", "في المائة" -> "PCT"
        "pp", "percentage point", "percentage points", "point de pourcentage", "points de pourcentage", "نقطة مئوية",
        "نقاط مئوية" -> "PP"
        "$", "us$", "usd", "dollar", "dollars" -> "USD"
        "€", "eur", "euro", "euros", "يورو" -> "EUR"
        "£", "gbp", "pound", "pounds", "sterling" -> "GBP"
        "jpy", "yen" -> "JPY"; "cny", "yuan", "rmb" -> "CNY"; "¥" -> "YEN_OR_YUAN"
        "lbp", "l.l", "ل.ل", "ليرة", "ليرات" -> "LBP"
        "tonne", "tonnes", "ton", "tons" -> "T"
        else -> if (u.startsWith("دولار")) "USD" else u.uppercase()
    }

    private fun compatible(a: String, b: String) =
        a == b || (setOf(a, b) - "YEN_OR_YUAN").let { it.size == 1 && it.single() in setOf("JPY", "CNY") }

    fun figures(t: String): List<Figure> {
        val text = NumberTokens.normalizeDigits(t)
        return OCCURRENCE.findAll(text).mapNotNull { m ->
            val value = NumberTokens.canonical(m.value.filterNot { it == ' ' || it == ' ' || it == ' ' }) ?: return@mapNotNull null
            val rest = text.substring(m.range.last + 1)
            val scale = SCALE.firstOrNull { it.first.containsMatchIn(rest) }?.second
            val unit = if (LEBANESE_POUND.containsMatchIn(rest)) "lbp" else
                UNIT.find(rest)?.groupValues?.get(1) ?: UNIT_BEFORE.find(text.substring(0, m.range.first))?.groupValues?.get(1)
            val window = text.substring(maxOf(0, m.range.first - 25), minOf(text.length, m.range.last + 45))
            val period = PERIODS.filter { it.second.containsMatchIn(window) }.map { it.first }.singleOrNull()
            Figure(value, scale, unit?.let(::unitCode), period, m.range.first)
        }.toList()
    }

    /** The first context mismatch between the sentence [claim] and its [quotes] (both lower-cased), or null. */
    fun mismatch(claim: String, quotes: List<String>): String? {
        val said = figures(claim).filterNot { NumberMatch.isYearToken(it.value) }
        val given = quotes.flatMap(::figures)
        for (f in said) {
            val same = given.filter { it.value == f.value }
            if (same.isEmpty()) continue
            if (f.unit != null && same.all { it.unit != null && !compatible(it.unit, f.unit) }) return "unit_mismatch"
            val scaled = f.scale?.let { BigDecimal(f.value).multiply(it) }
            if (f.scale != null && same.all { it.scale != null && it.scale.compareTo(f.scale) != 0 } &&
                given.none { g -> g.scale != null && scaled != null && BigDecimal(g.value).multiply(g.scale).compareTo(scaled) == 0 })
                return "magnitude_mismatch"
            if (f.period != null && same.all { it.period != null && it.period != f.period }) return "period_mismatch"
        }
        return null
    }

    private val BREAK = Regex("[,;:،؛]|(?<![\\p{L}])(?:and|while|whereas|but|et|mais|y|pero|und|aber|e|ma|и|а|ve|و|بينما|لكن)(?![\\p{L}])")

    /** Distance between two positions; crossing a clause break (comma, "and", "while"…) counts as far away. */
    private fun gap(text: String, a: Int, b: Int): Int {
        val between = text.substring(minOf(a, b), maxOf(a, b))
        return kotlin.math.abs(a - b) + if (BREAK.containsMatchIn(between)) 1000 else 0
    }

    /**
     * Association by position in the original quotes (case kept for names): in a quote that dates or names several
     * figures, a figure belongs to the nearest year and to the nearest preceding name.
     */
    fun association(claim: String, quotes: List<String>): String? {
        val claimYears = NumberTokens.extract(claim).filter(NumberMatch::isYearToken).toSet()
        val claimNames = NAME.findAll(claim).filter { it.value !in ClaimEvidence.NOT_NAMES }.map { it.value.lowercase() }.toSet()
        val values = NumberTokens.extract(claim).filterNot(NumberMatch::isYearToken)
        for (quote in quotes) {
            val text = NumberTokens.normalizeDigits(quote)
            val figs = OCCURRENCE.findAll(text).mapNotNull { m -> NumberTokens.canonical(m.value)?.let { it to m.range.first } }.toList()
            val years = figs.filter { NumberMatch.isYearToken(it.first) }
            val names = NAME.findAll(text).filter { it.value !in ClaimEvidence.NOT_NAMES }.map { it.value.lowercase() to it.range.first }.toList()
            for (v in values) {
                val at = figs.filter { it.first == v }.map { it.second }
                if (at.isEmpty()) continue
                if (claimYears.size == 1 && years.map { it.first }.distinct().size >= 2 &&
                    at.none { pos -> years.minByOrNull { gap(text, it.second, pos) }?.first in claimYears })
                    return "date_association_mismatch"
                // The quote ties this figure to another name, and ties another figure to the sentence's name. (Both
                // sides are required: in German every noun is capitalised, so one nearby noun proves nothing.)
                fun owner(pos: Int) = (names.filter { it.second < pos }.maxByOrNull { it.second }
                    ?: names.minByOrNull { kotlin.math.abs(it.second - pos) })?.first
                val others = figs.filter { !NumberMatch.isYearToken(it.first) && it.first != v }
                if (at.none { owner(it) in claimNames } && others.any { owner(it.second) in claimNames })
                    return "entity_association_mismatch"
            }
        }
        return null
    }
}
