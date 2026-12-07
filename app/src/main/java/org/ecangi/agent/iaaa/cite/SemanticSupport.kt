package org.ecangi.agent.iaaa.cite

import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale

/**
 * C5.4 positive support (Batch 2, AUD-01). A verbatim quote proves only that the page says its own words; it does not
 * prove the sentence it is cited for. A cited sentence is SUPPORTED only when one of two things establishes it:
 *  1. Deterministic: every meaningful word of the sentence is in its quotes (same wording, light stemming). Numbers are
 *     checked separately (NumberMatch, ClaimEvidence). A changed predicate, an added name, a first-word or non-Latin
 *     entity, or any word the quotes do not contain is not deterministic support.
 *  2. Assessment: the existing model provider reads the sentence beside its quotes and answers whether the quotes state
 *     it (SemanticJudge, run by ChatTurn before the reply is built). This covers paraphrase and translation. The model's
 *     verdict is never evidence by itself: the evidence remains the verbatim quote, and the verdict can only accept or
 *     reject the relation between that quote and the sentence. Its reason is kept as "semantic_assessment".
 * Otherwise the sentence is UNVERIFIED ("support_not_established"): unknown is never shown as supported.
 * Uncited research sentences that the assessment classifies as specific facts become UNVERIFIED ("uncited_fact");
 * analysis, inference and connective prose stay as written (PLAIN).
 */
object SemanticSupport {
    enum class Verdict { SUPPORTED, PARTIAL, CONTRADICTED, UNRELATED, UNCERTAIN, FACT, ANALYSIS }

    /** Reason codes produced from verdicts (also used by RevisionRound). */
    fun reasonFor(v: Verdict): String? = when (v) {
        Verdict.SUPPORTED -> "semantic_assessment"
        Verdict.PARTIAL -> "partially_supported"
        Verdict.CONTRADICTED -> "contradicted_by_source"
        Verdict.UNRELATED -> "quote_does_not_support"
        Verdict.UNCERTAIN -> "uncertain_in_source"
        Verdict.FACT -> "uncited_fact"
        Verdict.ANALYSIS -> null
    }

    private val marks = Regex("[\\p{Mn}ـ]")
    private val TOKEN = Regex("[\\p{L}\\p{M}]+")
    private val CJK = Regex("[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}\\p{IsHangul}]")

    /** Function words of the most frequent languages: they carry no claim of their own. Not a semantic dictionary. */
    private val FUNCTION = setOf(
        "the", "and", "for", "with", "from", "that", "this", "these", "those", "its", "are", "was", "were", "been", "being",
        "has", "have", "had", "into", "than", "then", "also", "which", "who", "whom", "whose", "there", "their", "they",
        "his", "her", "our", "will", "would", "can", "shall", "should", "about", "per", "while", "when", "where", "what",
        "les", "des", "une", "est", "sont", "été", "dans", "par", "pour", "sur", "avec", "que", "qui", "cette", "ces", "son",
        "ses", "leur", "leurs", "aux", "del", "los", "las", "una", "uno", "con", "por", "para", "fue", "der", "die", "das",
        "den", "dem", "und", "ist", "sind", "war", "ein", "eine", "einen", "mit", "von", "zu", "auf", "für", "dass",
        "في", "من", "على", "الى", "عن", "ان", "التي", "الذي", "هذا", "هذه", "ذلك", "تلك", "مع", "كان", "كانت", "او", "بين",
        "وفق", "حسب", "عام", "سنه")

    private fun arabic(t: String): String {
        var w = t.replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ة', 'ه').replace('ى', 'ي')
        for (p in listOf("وال", "بال", "فال", "كال", "لل", "ال")) if (w.startsWith(p) && w.length - p.length >= 3) { w = w.substring(p.length); break }
        if (w.length >= 5 && (w[0] == 'و' || w[0] == 'ف')) w = w.substring(1)
        return w
    }

    internal fun words(text: String): List<String> =
        TOKEN.findAll(Normalizer.normalize(CitedAnswerVerifier.stripMarkers(text), Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT).replace(marks, ""))
            .map { arabic(it.value) }.filter { it.length >= 3 && it !in FUNCTION }.toList()

    private fun same(a: String, b: String): Boolean {
        if (a == b) return true
        if (a.length < 4 || b.length < 4) return false
        val common = a.zip(b).takeWhile { it.first == it.second }.size
        return common >= maxOf(4, minOf(a.length, b.length) - 3)
    }

    /** Every meaningful word of [claim] is in [quotes]. Unspaced scripts are never decided here. */
    fun lexicallyStated(claim: String, quotes: List<String>): Boolean {
        if (CJK.containsMatchIn(claim)) return false
        val asked = words(claim)
        if (asked.isEmpty()) return false
        val given = quotes.flatMap(::words).toSet()
        return asked.all { w -> given.any { same(w, it) } }
    }

    // ---- assessment verdicts, kept for the reply built after the assessment (process memory only) ----------------

    private const val MAX = 512
    private val verdicts = object : LinkedHashMap<String, Verdict>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Verdict>?) = size > MAX
    }

    internal fun key(claim: String, quotes: List<String>): String {
        val text = CitedAnswerVerifier.stripMarkers(claim).trim() + "\u0001" + quotes.joinToString("\u0002") { it.trim() }
        return MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    fun verdict(claim: String, quotes: List<String>): Verdict? = synchronized(verdicts) { verdicts[key(claim, quotes)] }

    fun remember(claim: String, quotes: List<String>, v: Verdict) { synchronized(verdicts) { verdicts[key(claim, quotes)] = v } }

    internal fun clear() { synchronized(verdicts) { verdicts.clear() } }
}
