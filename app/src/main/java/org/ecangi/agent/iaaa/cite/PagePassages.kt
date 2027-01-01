package org.ecangi.agent.iaaa.cite

/**
 * The passages of the pages read in this reply that stand closest to a sentence: first by its figures, then by its
 * words. Nearness proves nothing; it only spares the mind from copying what Eagle can find by itself.
 */
internal class PagePassages(private val sources: Map<String, String>) {
    private class Passage(val text: String) {
        val numbers by lazy { NumberTokens.extract(text) }
        val words by lazy { SemanticSupport.words(text).toSet() }
    }

    private val kept = HashMap<String, List<Passage>>()
    private fun of(id: String) = kept.getOrPut(id) {
        SourceSentence.split(sources[id].orEmpty()).filter { it.length in SHORTEST..LONGEST }.map(::Passage)
    }

    /** [own] are the sentences of that page the writer itself named; they win when two stand equally close. */
    fun near(claim: String, id: String, own: List<String>): List<String> {
        val figures = NumberTokens.extract(NumberTokens.stripListPrefix(claim))
        val words = SemanticSupport.words(claim).toSet()
        val all = own.map(::Passage) + of(id)
        fun shared(p: Passage) = p.words.count { it in words }
        if (figures.isNotEmpty()) {
            fun holds(p: Passage, n: String) = n in p.numbers || NumberMatch.match(n, claim, p.numbers, 2) != null
            val whole = all.filter { p -> figures.all { holds(p, it) } }
            if (whole.isNotEmpty()) return listOf(whole.maxBy(::shared).text)
            adjacent(sources[id].orEmpty().take(REACH), figures).map(::Passage).maxByOrNull(::shared)?.let { return listOf(it.text) }
            // No single passage has them all: the fewest that together hold what the page holds.
            val left = figures.toMutableSet(); val out = mutableListOf<String>()
            while (left.isNotEmpty()) {
                val next = all.maxWithOrNull(compareBy({ p -> left.count { holds(p, it) } }, ::shared)) ?: break
                if (!left.removeAll { holds(next, it) }) break
                out += next.text
            }
            return out.ifEmpty { own }
        }
        val best = all.maxByOrNull(::shared)
        return if (best != null && words.isNotEmpty() && shared(best) * 2 > words.size) listOf(best.text) else own
    }

    companion object {
        private const val SHORTEST = 20
        private const val LONGEST = 1_200
        private const val REACH = 100_000

        /**
         * HTML tables are extracted as separate cell-sized lines, often with only a number in the value cell.
         * Recover a verbatim contiguous passage including the preceding label(s), not a fabricated sentence.
         * Bound the search by both fragment count and text length. The caller still performs every ordinary
         * literal, numeric, contextual and semantic check; these are candidates, never positive verdicts.
         */
        fun adjacent(page: String, needed: Set<String>): Sequence<String> = sequence {
            data class Part(val text: String, val start: Int, val end: Int, val numbers: Set<String>)
            var cursor = 0
            val parts = SentenceSplitter.split(page).mapNotNull { fragment ->
                val at = page.indexOf(fragment, cursor)
                if (at < 0) null else {
                    cursor = at + fragment.length
                    Part(fragment, at, cursor, NumberTokens.extract(fragment))
                }
            }
            for (i in parts.indices) {
                val first = parts[i]
                if (first.numbers.none { it in needed }) continue
                val covered = mutableSetOf<String>()
                val firstChar = NumberTokens.normalizeDigits(first.text.trimStart()).firstOrNull()
                val amountCell = firstChar?.let { it.isDigit() || it in "+-−" } == true
                // A value cell alone does not identify what it measures. Retain at least one preceding
                // fragment when a nearby label is available, e.g. "Euro\n\n96,370.33 LBP".
                val lead = amountCell && i > 0 && parts[i - 1].text.any(Char::isLetter) &&
                    parts[i - 1].numbers.none { it in needed }
                for (j in i until minOf(parts.size, i + 16)) {
                    if (parts[j].end - first.start > 700) break
                    covered.addAll(parts[j].numbers)
                    if (!covered.containsAll(needed)) continue
                    for (start in maxOf(0, i - 3)..i) {
                        if (lead && start == i) continue
                        if (j - start >= 16) continue
                        val length = parts[j].end - parts[start].start
                        if (length in 20..700) yield(page.substring(parts[start].start, parts[j].end))
                    }
                    break
                }
            }
        }
    }
}
