package org.ecangi.agent.iaaa.deepmemory

/**
 * Local hybrid retrieval: BM25 (exact words, TextIndex) fused with character-trigram similarity (catches
 * different forms of the same word across Arabic, Lebanese, English and French: "سيارتي" ~ "السيارة",
 * "travaille" ~ "travail") by Reciprocal Rank Fusion (k = 60, Cormack et al. 2009). No model, no network.
 * Results below a relevance floor are dropped, so unrelated memory is never sent. When he has switched on the small
 * model inside the phone, texts that mean the same in other words ([Near]) join the other lists.
 */
object HybridRetriever {
    private const val RRF_K = 60.0
    /** Under this two texts only share a mood: questions that no memory answers stayed below it in the trial. */
    const val MIN_NEAR = 0.22f

    /**
     * Nearness of meaning, from -1 to 1; null for a text not learnt yet, or as a whole when there is no such help now.
     */
    fun interface Near { fun scores(query: String, docs: List<String>): List<Float?>? }
    @Volatile var near: Near? = null

    /** Pure but for [near]: the texts of [docs] that mean what [query] asks, nearest first. */
    fun meant(query: String, docs: List<String>): List<Int> {
        val close = near?.scores(query, docs) ?: return emptyList()
        return close.indices.filter { (close[it] ?: -1f) >= MIN_NEAR }.sortedByDescending { close[it] }
    }

    /** Several orders of the same texts joined into one. */
    fun joined(orders: List<List<Int>>, limit: Int): List<Int> {
        val score = HashMap<Int, Double>()
        orders.forEach { order -> order.forEachIndexed { r, i -> score.merge(i, 1.0 / (RRF_K + r + 1), Double::plus) } }
        return score.entries.sortedByDescending { it.value }.take(limit).map { it.key }
    }


    /**
     * A small multilingual concept map (local classification): the owner asks "شو شغلي؟" and memory says
     * "يعمل: شركة شحن" or "Works: logistics" — different words, same concept. Matched on word starts.
     */
    private val CONCEPTS = mapOf(
        "home" to listOf("ساكن", "سكن", "يسكن", "بسكن", "اسكن", "عايش", "بعيش", "يعيش", "بيتي", "عنواني", "منطقتي",
            "live", "address", "habite", "domicile"),
        "work" to listOf("شغل", "بشتغل", "يشتغل", "يعمل", "عمل", "وظيف", "مهنة", "مهنت", "شركت", "job", "work",
            "career", "travail", "métier", "boulot"),
        "car" to listOf("سيار", "عربي", "car", "vehicle", "voiture"),
        "phone" to listOf("تلفون", "تليفون", "هاتف", "موبايل", "جوال", "phone", "mobile", "téléphone", "realme"),
        "name" to listOf("اسم", "إسم", "name", "nom"),
        "family" to listOf("مرت", "زوج", "جوز", "ابن", "إبن", "بنت", "ولاد", "اولاد", "أولاد", "خي", "اخت", "أخت",
            "امي", "أمي", "بيي", "wife", "husband", "son", "daughter", "kids", "children", "femme", "mari", "fils",
            "fille", "enfant"),
        "food" to listOf("قهو", "اكل", "أكل", "طعام", "coffee", "food", "eat", "café", "manger"),
        "appointment" to listOf("موعد", "ميعاد", "إيمتى", "ايمتى", "امتى", "appointment", "meeting", "when", "rendez",
            "quand"))

    /** Pure: the concepts a text touches. */
    fun concepts(text: String): Set<String> {
        val words = TextIndex.normalize(text).split(Regex("[^\\p{L}\\p{Nd}]+")).map {
            it.removePrefix("ال").removePrefix("و") }
        return CONCEPTS.filter { (_, stems) -> stems.any { s -> val n = TextIndex.normalize(s)
            words.any { it.startsWith(n) } } }.keys
    }
    const val MIN_TRIGRAM = 0.22

    private fun grams(text: String): Map<String, Int> {
        val out = HashMap<String, Int>()
        TextIndex.tokens(text).forEach { t ->
            val w = " $t "
            if (w.length < 3) return@forEach
            for (i in 0..w.length - 3) out.merge(w.substring(i, i + 3), 1, Int::plus)
        }
        return out
    }

    /** Pure: cosine similarity of character trigrams (0..1). */
    fun similarity(a: String, b: String): Double = cosine(grams(a), grams(b))

    private fun cosine(x: Map<String, Int>, y: Map<String, Int>): Double {
        if (x.isEmpty() || y.isEmpty()) return 0.0
        val dot = x.entries.sumOf { (k, v) -> v.toDouble() * (y[k] ?: 0) }
        val nx = Math.sqrt(x.values.sumOf { it.toDouble() * it })
        val ny = Math.sqrt(y.values.sumOf { it.toDouble() * it })
        return dot / (nx * ny)
    }

    /** Indices of the most relevant [docs] for [query], best first (only relevant ones, at most [limit]). */
    fun rank(query: String, docs: List<String>, limit: Int): List<Int> {
        if (docs.isEmpty() || query.isBlank()) return emptyList()
        val bm = TextIndex.rank(query, docs, docs.size).map { it.first }
        val q = grams(query)
        val sims = docs.map { cosine(q, grams(it)) }
        val tri = sims.indices.filter { sims[it] >= MIN_TRIGRAM }.sortedByDescending { sims[it] }
        val qc = concepts(query)
        val con = if (qc.isEmpty()) emptyList() else docs.indices.map { it to (concepts(docs[it]) intersect qc).size }
            .filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }
        return joined(listOf(bm, tri, con, meant(query, docs)), limit)
    }
}
