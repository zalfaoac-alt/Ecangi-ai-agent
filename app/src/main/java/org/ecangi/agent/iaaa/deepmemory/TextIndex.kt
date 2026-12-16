package org.ecangi.agent.iaaa.deepmemory

import kotlin.math.ln

/**
 * Keyword search that runs on the phone: Okapi BM25 (k1 = 1.5, b = 0.75, the defaults of the widely used
 * rank_bm25 library, Apache-2.0) with light Arabic, English and French normalisation. No server, no model.
 */
object TextIndex {
    private const val K1 = 1.5
    private const val B = 0.75
    private val DIACRITICS = Regex("[\\u064B-\\u065F\\u0670\\u0640]")
    private val SPLIT = Regex("[^\\p{L}\\p{Nd}]+")
    private val STOP = setOf(
        "في", "من", "على", "الى", "إلى", "عن", "مع", "هذا", "هذه", "ذلك", "التي", "الذي", "ما", "ماذا", "هل", "او", "أو",
        "ان", "أن", "كان", "لا", "لم", "قد", "كل", "بعد", "قبل", "عند", "انا", "انت", "هو", "هي", "نحن", "لي", "لك",
        "the", "a", "an", "of", "to", "in", "on", "and", "or", "is", "are", "was", "for", "with", "what", "how", "about",
        "le", "la", "les", "de", "des", "du", "un", "une", "et", "est", "pour", "que", "qui", "dans", "sur")

    fun normalize(text: String): String = DIACRITICS.replace(text.lowercase(), "")
        .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ٱ', 'ا')
        .replace('ة', 'ه').replace('ى', 'ي').replace('ؤ', 'و').replace('ئ', 'ي')

    fun tokens(text: String): List<String> = normalize(text).split(SPLIT).mapNotNull { raw ->
        var t = raw
        if (t.length > 4 && (t.startsWith("وال") || t.startsWith("بال") || t.startsWith("فال"))) t = t.substring(3)
        else if (t.length > 3 && t.startsWith("ال")) t = t.substring(2)
        t.takeIf { it.length >= 2 && it !in STOP }
    }

    /** Indices of the best documents for [query], best first, with their scores (only scores above zero). */
    fun rank(query: String, docs: List<String>, limit: Int, corpusSize: Long? = null,
             corpusDf: Map<String, Long>? = null): List<Pair<Int, Double>> {
        val q = tokens(query).distinct()
        if (q.isEmpty() || docs.isEmpty()) return emptyList()
        val docTokens = docs.map { tokens(it) }
        val avg = docTokens.sumOf { it.size }.toDouble() / docTokens.size
        val df = HashMap<String, Int>()
        docTokens.forEach { t -> t.toSet().forEach { df[it] = (df[it] ?: 0) + 1 } }
        // The archive ranks only the candidate rows but with the whole corpus's size and word counts (real IDF).
        val n = corpusSize ?: docs.size.toLong()
        return docTokens.mapIndexed { i, t ->
            val tf = t.groupingBy { it }.eachCount()
            val score = q.sumOf { term ->
                val f = tf[term] ?: return@sumOf 0.0
                val have = corpusDf?.get(term) ?: (df[term] ?: 0).toLong()
                val idf = ln(1 + (n - have + 0.5) / (have + 0.5))
                idf * f * (K1 + 1) / (f + K1 * (1 - B + B * t.size / avg.coerceAtLeast(1.0)))
            }
            i to score
        }.filter { it.second > 0 }.sortedByDescending { it.second }.take(limit)
    }
}
