package org.ecangi.agent.iaaa.cite

import java.text.Normalizer
import java.util.Locale

/**
 * C5.4: what a verbatim quote may and may not prove about the sentence it is cited for. Matching words and numbers are
 * not support: a quote that hedges, reports an allegation, sets a condition, estimates, gives a range, speaks of
 * another
 * named entity, uses another unit, states the opposite in another language, or is old while the sentence says "now"
 * does not establish the sentence as written. Each check is a narrow deterministic veto that returns a reason code; the
 * sentence is then shown as unverified and sent to the existing revision round. Nothing here proves a sentence true.
 *
 * Multilingual by design: markers of many languages are in one set and both sides are tested against all of them, so a
 * French quote and an Arabic sentence are compared by meaning markers, not by shared words. Unknown languages simply
 * add no veto (the other checks still apply); they never make a sentence supported.
 */
internal object ClaimEvidence {
    private val marks = Regex("[\\p{Mn}ـ]")

    private fun norm(s: String): String =
        Normalizer.normalize(CitedAnswerVerifier.stripMarkers(s), Normalizer.Form.NFKC).lowercase(Locale.ROOT).replace(marks, "")

    /** Uncertainty: the source says it may be so ("may" beside a number is the month and is removed first). Arabic
     *  "قد" counts only before a present-tense verb (before a past verb it affirms). */
    private val MONTH_MAY = Regex("\\d\\s*may(?![\\p{L}])|(?<![\\p{L}])may\\s*\\d")
    private fun hedged(t: String) = UNCERTAIN.containsMatchIn(MONTH_MAY.replace(t, " "))
    private val UNCERTAIN = Regex("(?<![\\p{L}])(?:may|might|could|possibly|perhaps|probably|likely|unlikely|" +
        "potentially|uncertain|unclear|suggests?|appears? to|seems? to|pourrai(?:t|ent)|peut-être|peut etre|probablement|" +
        "possiblement|semble(?:nt)?|podría[n]?|quizás?|posiblemente|probablemente|könnte[n]?|vielleicht|möglicherweise|" +
        "wahrscheinlich|potrebbe(?:ro)?|forse|probabilmente|poderia[m]?|talvez|possivelmente|provavelmente|может|возможно|" +
        "вероятно|olabilir|belki|muhtemelen|शायद|संभवतः|ربما|يحتمل|محتمل|من المحتمل|يبدو|قد(?= [يتنأ])|شاید|احتمالا|ممکن است)" +
        "(?![\\p{L}])|可能|或许|也许|かもしれ|수도 있|아마")

    /** A reported allegation or rumour: the source attributes it, it does not establish it. */
    private val ALLEGED = Regex("(?<![\\p{L}])(?:allegedly|alleged|reportedly|accused|purported(?:ly)?|unconfirmed|rumou?red|" +
        "rumou?rs?|présumée?s?|prétendument|aurai(?:t|ent)|presuntamente|supuestamente|presunt[oa]s?|angeblich|mutmaßlich|" +
        "presuntamente|avrebbe(?:ro)?|alegadamente|supostamente|якобы|предположительно|iddia\\p{L}*|يزعم|يُزعم|مزعوم\\p{L}*|" +
        "زعم|اتهم\\p{L}*|متهم\\p{L}*|غير مؤكد\\p{L}*|بحسب تقارير|أفادت تقارير|ادعا\\p{L}*)(?![\\p{L}])|据称|涉嫌|とされる|疑い")

    /** A condition the statement depends on. */
    private val CONDITION = Regex("(?<![\\p{L}])(?:if|unless|provided that|subject to|only when|in case|sauf si|à condition|" +
        "sous réserve|s['’]il|siempre que|salvo que|wenn|falls|sofern|purché|desde que|если|eğer|şartıyla|إذا|اذا|لو|" +
        "بشرط|شرط أن|ما لم|اگر)(?![\\p{L}])|如果|若|場合|なら")

    /** An approximation or bound written just before a number. */
    private val ESTIMATE = Regex("(?<![\\p{L}])(?:about|around|approximately|roughly|nearly|almost|some|estimated|an estimated|" +
        "over|more than|less than|at least|up to|under|environ|près de|quelque|plus de|moins de|au moins|jusqu['’]à|" +
        "aproximadamente|unos|cerca de|más de|etwa|rund|ungefähr|über|mehr als|circa|quasi|oltre|около|примерно|более|" +
        "yaklaşık|लगभग|حوالي|حوالى|نحو|قرابة|تقريبا|تقريباً|أكثر من|اكثر من|أقل من|ما يقارب|ما لا يقل عن|تقریبا|حدود)" +
        "(?![\\p{L}])|约|大约|超过|約|以上|약")
    private val ESTIMATE_BEFORE_NUMBER = Regex("(?:${ESTIMATE.pattern})\\s{0,3}[$€£¥]?\\s?\\d")

    /** A range "5-7", "5 to 7", "entre 5 et 7": two values that are not both years and not a change "from 5 to 7". */
    private val RANGE = Regex("(?<![\\p{L}\\d.,])(\\d[\\d.,]*)\\s*(?:–|—|-|~|to|à|a|al|bis|до|إلى|الى|至)\\s*(\\d[\\d.,]*)")
    private val CHANGE_FROM = Regex("(?:from|de|desde|von|da|от|من|从|du)\\s*\\S{0,3}\\s*$")
    private fun ranged(t: String): Boolean = RANGE.findAll(NumberTokens.normalizeDigits(t)).any { m ->
        !(NumberMatch.isYearToken(m.groupValues[1]) && NumberMatch.isYearToken(m.groupValues[2])) &&
            !CHANGE_FROM.containsMatchIn(t.substring(0, m.range.first).takeLast(12))
    }

    /** The sentence speaks of the present. */
    private val PRESENT = Regex("(?<![\\p{L}])(?:currently|now|today|at present|as of now|still|latest|current|actuellement|" +
        "aujourd['’]hui|en ce moment|actuel(?:le)?|actualmente|hoy|aktuell|derzeit|heute|attualmente|oggi|atualmente|hoje|" +
        "сейчас|в настоящее время|şu anda|günümüzde|अभी|वर्तमान|حاليا|حالياً|الآن|الان|الحالي|الحالية|اليوم|اکنون|فعلا)" +
        "(?![\\p{L}])|目前|现在|現在|현재")

    private val NEGATION = Regex("(?<![\\p{L}])(?:not|no|never|none|neither|nor|ne|n['’]|pas|jamais|aucun\\p{L}*|nunca|ningún|" +
        "ninguna|nicht|kein\\p{L}*|nie|niemals|non|mai|nessun\\p{L}*|não|nenhum\\p{L}*|не|нет|никогда|değil|yok|नहीं|" +
        "कभी नहीं|لا|لم|لن|ليس|ليست|مش|غير|نه|نیست|هرگز|نمی\\p{L}*)(?![\\p{L}])|n['’]t(?![\\p{L}])|[不没沒]|" +
        "ない|ません|않|없|못")

    /** Opposite directions (rose/fell, opened/closed, won/lost, approved/rejected, bought/sold) in many languages. */
    private fun words(vararg w: String) = Regex("(?<![\\p{L}])(?:" + w.joinToString("|") + ")(?![\\p{L}])")
    private val OPPOSITES = listOf(
        words("rose", "rise[sn]?", "rising", "increase[ds]?", "increasing", "grew", "grow(?:s|n|ing)?", "climbed", "jumped",
            "surged", "gained", "hausse", "augment\\p{L}*", "progress\\p{L}*", "aument\\p{L}*", "subió", "stieg",
            "gestiegen", "anstieg", "crebbe", "cresciut\\p{L}*", "вырос\\p{L}*", "рост\\p{L}*", "arttı", "artış",
            "ارتفع\\p{L}*", "ارتفاع", "زاد\\p{L}*", "زيادة", "نما", "نمو", "صعد\\p{L}*", "افزایش", "बढ़\\p{L}*") to
        words("fell", "fall(?:s|en|ing)?", "declined?", "declines", "declining", "decrease[ds]?", "decreasing", "dropped",
            "shrank", "slumped", "plunged", "baiss\\p{L}*", "diminu\\p{L}*", "recul\\p{L}*", "chut\\p{L}*", "cayó",
            "disminu\\p{L}*", "bajó", "gesunken", "sank", "rückgang", "calo", "calat\\p{L}*", "упал\\p{L}*",
            "снижен\\p{L}*", "düştü", "düşüş", "انخفض\\p{L}*", "انخفاض", "تراجع\\p{L}*", "هبط\\p{L}*", "کاهش", "घट\\p{L}*"),
        words("opened", "opens", "inaugurated", "launched", "ouvert\\p{L}*", "inauguré\\p{L}*", "abrió", "eröffnet",
            "aperto", "открыл\\p{L}*", "açtı", "افتتح\\p{L}*") to
        words("closed", "closes", "shut", "shuttered", "fermé\\p{L}*", "ferme", "fermeture", "cerró", "geschlossen",
            "chiuso", "закрыл\\p{L}*", "kapattı", "أغلق\\p{L}*", "إغلاق"),
        words("won", "wins", "victory", "gagné", "remporté\\p{L}*", "ganó", "gewonnen", "vinto", "выиграл\\p{L}*",
            "kazandı", "فاز\\p{L}*") to
        words("lost", "loses", "defeated", "perdu\\p{L}*", "perdió", "verloren", "perso", "проиграл\\p{L}*", "kaybetti",
            "خسر\\p{L}*"),
        words("approved", "adopted", "ratified", "approuvé\\p{L}*", "adopté\\p{L}*", "aprobó", "genehmigt",
            "approvato", "одобрил\\p{L}*", "onayladı", "أقر\\p{L}*", "وافق\\p{L}*") to
        words("rejected", "vetoed", "refused", "rejeté\\p{L}*", "refusé\\p{L}*", "rechazó", "abgelehnt", "respinto",
            "отклонил\\p{L}*", "reddetti", "رفض\\p{L}*"),
        words("acquired", "bought", "purchased", "acquis", "racheté\\p{L}*", "compró", "gekauft", "acquistato",
            "купил\\p{L}*", "اشترى", "استحوذ\\p{L}*") to
        words("sold", "divested", "vendu\\p{L}*", "cédé\\p{L}*", "vendió", "verkauft", "venduto", "продал\\p{L}*",
            "sattı", "باع\\p{L}*")
    )
    private val CJK_UP = Regex("上升|增长|增加|増加|上昇|증가")
    private val CJK_DOWN = Regex("下降|减少|減少|下落|감소")

    /** The sentence says one direction, the quote only the opposite one. */
    private fun opposite(c: String, q: String): Boolean =
        OPPOSITES.any { (a, b) -> onlyOpposite(c, q, a, b) || onlyOpposite(c, q, b, a) } || cjkOpposite(c, q)



    private fun cjkOpposite(c: String, q: String): Boolean =
        ((OPPOSITES[0].first.containsMatchIn(c) || CJK_UP.containsMatchIn(c)) && CJK_DOWN.containsMatchIn(q) &&
            !CJK_UP.containsMatchIn(q)) || ((OPPOSITES[0].second.containsMatchIn(c) || CJK_DOWN.containsMatchIn(c)) &&
            CJK_UP.containsMatchIn(q) && !CJK_DOWN.containsMatchIn(q))

    private fun script(s: String): Char? = s.firstOrNull { it.isLetter() }?.let { c ->
        when (Character.UnicodeScript.of(c.code)) {
            Character.UnicodeScript.LATIN -> 'L'; Character.UnicodeScript.ARABIC -> 'A'
            Character.UnicodeScript.CYRILLIC -> 'C'; Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA,
            Character.UnicodeScript.KATAKANA, Character.UnicodeScript.HANGUL -> 'H'
            Character.UnicodeScript.DEVANAGARI -> 'D'; else -> '?'
        }
    }

    /** Capitalised Latin names in the sentence (not its first word, not months or common sentence words). */
    private val NAME = Regex("(?<=[\\s(\"'«“])[A-Z][\\p{L}&.-]+")
    internal val NOT_NAMES = setOf("The", "This", "That", "These", "In", "On", "At", "By", "For", "And", "But", "It", "Its",
        "January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November",
        "December", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday", "According", "I", "A", "An")
    private val WORD = Regex("[\\p{L}\\p{N}]{3,}")

    /**
     * [quotes]: the verified quotes cited by the sentence; [pages]: the full text of the cited pages (may be empty);
     * [currentYear]: for "now" versus an old source. Returns a reason code, or null when no veto applies.
     */
    fun veto(claim: String, quotes: List<String>, pages: List<String>, currentYear: Int, declaredYears: List<Int> = emptyList()): String? {
        if (quotes.isEmpty()) return null
        val c = norm(claim)
        val q = norm(quotes.joinToString(" … "))
        // Opposite polarity across scripts (a translated claim): QuotePolarity only compares identical wording.
        val single = quotes.flatMap { SentenceSplitter.split(it) }.singleOrNull()
        if (single != null && script(c) != null && script(norm(single)) != null && script(c) != script(norm(single)) &&
            NEGATION.containsMatchIn(c) != NEGATION.containsMatchIn(norm(single))) return "translation_polarity_conflict"
        if (opposite(c, q)) return "contradicted_by_source"
        if (ALLEGED.containsMatchIn(q) && !ALLEGED.containsMatchIn(c) && !hedged(c)) return "allegation_in_source"
        if (hedged(q) && !hedged(c) && !ALLEGED.containsMatchIn(c)) return "uncertain_in_source"
        if (CONDITION.containsMatchIn(q) && !CONDITION.containsMatchIn(c)) return "condition_in_source"
        val claimNumbers = NumberTokens.extract(c)
        if (claimNumbers.isNotEmpty()) {
            if (ESTIMATE_BEFORE_NUMBER.containsMatchIn(NumberTokens.normalizeDigits(q)) && !ESTIMATE.containsMatchIn(c) &&
                !hedged(c)) return "estimate_in_source"
            if (ranged(q) && !ranged(c) && !ESTIMATE.containsMatchIn(c)) return "range_in_source"
            NumberContext.mismatch(c, quotes.map(::norm))?.let { return it }
            NumberContext.association(CitedAnswerVerifier.stripMarkers(claim), quotes)?.let { return it }
        }
        chronology(c, q, pages, claimNumbers, TemporalContext(currentYear, declaredYears))?.let { return it }
        // Another named entity: a close paraphrase of the quote whose name is nowhere in the cited pages or quotes.
        val raw = CitedAnswerVerifier.stripMarkers(claim)
        val names = NAME.findAll(raw).map { it.value.trimEnd('.', '-') }.filter { it.length >= 2 && it !in NOT_NAMES }.toSet()
        if (names.isNotEmpty()) {
            val claimWords = WORD.findAll(c).map { it.value }.toSet()
            val quoteWords = WORD.findAll(q).map { it.value }.toSet()
            val overlap = if (claimWords.isEmpty()) 0.0 else claimWords.count { it in quoteWords }.toDouble() / claimWords.size
            val evidence = norm((pages + quotes).joinToString("\n"))
            if (overlap >= 0.5 && names.any { !evidence.contains(it.lowercase(Locale.ROOT)) }) return "entity_not_in_source"
        }
        return null
    }

    /** Said in a page about the quoted text: it was later amended, replaced or repealed. */
    private val SUPERSEDED = Regex("(?<![\\p{L}])(?:amended|repealed|replaced|superseded|abrogated|revoked|abrogé\\p{L}*|" +
        "modifié\\p{L}*|remplacé\\p{L}*|derogad\\p{L}*|modificad\\p{L}*|aufgehoben|geändert|ersetzt|abrogat\\p{L}*|" +
        "отменен\\p{L}*|изменен\\p{L}*|ألغي|الغي|ملغى|ملغاة|عدل|معدل\\p{L}*|استبدل\\p{L}*)(?![\\p{L}])")

    /**
     * C5.6 claim-relevant chronology. Only a sentence that says "now" is tested. A dated figure (the quote gives its
     * year)
     * presented as current must be from this or last year; an undated figure presented as current, from a page that
     * declares no date, is "currentness_unknown"; a page that declares only an old date dates its figure. A rule or
     * fact
     * without a figure (an older law still in force) is not judged by age. A page that says the text was later amended,
     * repealed or replaced (with a later year) makes it "possibly_superseded". Declared page dates are self-declared
     * and
     * used only when the quote itself gives no year.
     */
    private data class TemporalContext(val year: Int, val declared: List<Int>)

    private fun chronology(c: String, q: String, pages: List<String>, claimNumbers: Set<String>,
                           dates: TemporalContext): String? {
        val (currentYear, declared) = dates
        if (!PRESENT.containsMatchIn(c)) return null
        val claimYears = claimNumbers.filter(NumberMatch::isYearToken).map { it.toInt() }
        if (claimYears.any { it >= currentYear - 1 }) return null
        val years = NumberTokens.extract(q).filter(NumberMatch::isYearToken).map { it.toInt() }
        val latest = years.maxOrNull()
        if (latest != null) {
            val later = pages.flatMap { NumberTokens.extract(it) }.filter(NumberMatch::isYearToken).map { it.toInt() }.filter { it > latest }
            if (later.isNotEmpty() && pages.any { SUPERSEDED.containsMatchIn(norm(it)) }) return "possibly_superseded"
        }
        val figures = claimNumbers.filterNot(NumberMatch::isYearToken)
        if (figures.isEmpty()) return null
        return when {
            latest != null -> if (latest <= currentYear - 2) "possibly_outdated" else null
            declared.isEmpty() -> "currentness_unknown"
            declared.max() <= currentYear - 2 -> "possibly_outdated"
            else -> null
        }
    }

    /** +1 when [text] says a rise, -1 a fall, 0 neither or both (used to bind a change to its direction). */
    internal fun direction(text: String): Int {
        val t = norm(text)
        val up = OPPOSITES[0].first.containsMatchIn(t) || CJK_UP.containsMatchIn(t)
        val down = OPPOSITES[0].second.containsMatchIn(t) || CJK_DOWN.containsMatchIn(t)
        return if (up == down) 0 else if (up) 1 else -1
    }

    /** Revision guidance for each reason, used by RevisionRound. */
    val GUIDANCE = mapOf(
        "contradicted_by_source" to "the quote states the opposite (rose/fell, opened/closed, won/lost, approved/rejected)",
        "translation_polarity_conflict" to "the quote, in another language, says the opposite (negation)",
        "allegation_in_source" to "the source only reports an allegation or rumour: attribute it, do not state it as fact",
        "uncertain_in_source" to "the source says it may be so: keep its uncertainty",
        "condition_in_source" to "the source states a condition: keep the condition",
        "estimate_in_source" to "the source gives an estimate or bound: keep 'about', 'more than' or the like",
        "range_in_source" to "the source gives a range: keep the range",
        "unit_mismatch" to "the quoted figure is in another unit, currency or percentage kind",
        "possibly_outdated" to "the figure is dated two or more years ago: give its year instead of 'now', or find a current source",
        "possibly_superseded" to "the page says this text was later amended, replaced or repealed: find the version in force",
        "currentness_unknown" to "no date is known for this figure: give the source's date or do not call it current",
        "magnitude_mismatch" to "the quoted figure is in another magnitude (thousand, million, billion)",
        "period_mismatch" to "the quoted figure is for another period (per month, per year, per day)",
        "date_association_mismatch" to "in the quote, this figure belongs to another year",
        "entity_association_mismatch" to "in the quote, this figure belongs to another named entity",
        "quote_does_not_support" to "the quote does not address this sentence: cite a quote that states it",
        "support_not_established" to "the quote's words do not state this sentence: quote the passage that says it",
        "uncited_fact" to "this specific fact has no citation: cite a verbatim quote or present it as your inference",
        "figure_outside_quote" to "the figure is elsewhere on the page, not in the quote: quote the passage with the figure",
        "entity_not_in_source" to "the name in the sentence is not in the cited page: the quote is about something else",
        "partially_supported" to "only some figures are in the quotes: cite each figure or remove it"
    )
}

private fun onlyOpposite(c: String, q: String, a: Regex, b: Regex): Boolean =
    a.containsMatchIn(c) && !a.containsMatchIn(q) && b.containsMatchIn(q) && !b.containsMatchIn(c)
