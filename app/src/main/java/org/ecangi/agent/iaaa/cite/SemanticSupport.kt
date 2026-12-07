package org.ecangi.agent.iaaa.cite

import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale

/**
 * C5.4 positive support (AUD-01). A verbatim quote proves only that the page says its own words; it does not prove the
 * sentence it is cited for. A cited sentence is SUPPORTED only when one of two things establishes it:
 *  1. Deterministic, literal (Batch 3): the sentence, word for word and in order (only case, diacritics, Arabic letter
 *     forms and punctuation ignored; numbers compared by value, signs kept), is the beginning of one quoted sentence,
 *     and the rest of that quoted sentence adds no negation. Word membership, stemming or similarity never decide
 *     anything: "the customer paid the supplier" is not "the supplier paid the customer", "shall" is not "can",
 *     "contract" is not "contractor". Everything else goes to the assessment.
 *  2. Assessment: the existing primary model reads the sentence beside its quotes and answers whether the quotes state
 *     it (SemanticJudge, run by ChatTurn before the reply is built). This covers paraphrase and translation. The
 *     verdict is never evidence by itself: the evidence remains the verbatim quote; it only accepts or rejects the
 *     relation. Its basis is kept as "semantic_assessment".
 * Otherwise the sentence is UNVERIFIED ("support_not_established"; uncited research statements "not_assessed"):
 * unknown is never shown as supported. Verdicts are kept per turn scope (the turn's own tool records) in memory only.
 */
object SemanticSupport {
    enum class Verdict { SUPPORTED, PARTIAL, CONTRADICTED, UNRELATED, UNCERTAIN, OUTDATED, FACT, ANALYSIS }

    /** Reason codes produced from verdicts (also used by RevisionRound). */
    fun reasonFor(v: Verdict): String? = when (v) {
        Verdict.SUPPORTED -> "semantic_assessment"
        Verdict.PARTIAL -> "partially_supported"
        Verdict.CONTRADICTED -> "contradicted_by_source"
        Verdict.UNRELATED -> "quote_does_not_support"
        Verdict.UNCERTAIN -> "uncertain_in_source"
        Verdict.OUTDATED -> "possibly_outdated"
        Verdict.FACT -> "uncited_fact"
        Verdict.ANALYSIS -> null
    }

    private val marks = Regex("[\\p{Mn}\u0640]")
    private val TOKEN = Regex("(?<![\\p{L}\\p{N}])[-\u2212+]?\\d+(?:[.,]\\d+)*|[\\p{L}\\p{M}]+|\\p{N}+")
    private val WORDS = Regex("[\\p{L}\\p{M}]+")
    private val CJK = Regex("[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}\\p{IsHangul}]")
    private val NEGATION = Regex("(?<![\\p{L}])(?:not|no|never|none|nor|ne|pas|jamais|aucun\\p{L}*|nunca|nicht|kein\\p{L}*|" +
        "non|não|не|нет|değil|नहीं|لا|لم|لن|ليس|ليست|غير|نه|نیست)(?![\\p{L}])|n['’]t(?![\\p{L}])")

    private fun normal(text: String): String =
        Normalizer.normalize(CitedAnswerVerifier.stripMarkers(text), Normalizer.Form.NFKC).lowercase(Locale.ROOT)
            .replace(marks, "").replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ة', 'ه').replace('ى', 'ي')

    /** The sentence as comparable tokens: words as written, numbers by value with their sign. */
    private fun tokens(text: String): List<String> =
        TOKEN.findAll(NumberTokens.normalizeDigits(normal(text))).map { m ->
            if (m.value.any(Char::isDigit)) NumberTokens.canonical(m.value) ?: m.value else m.value
        }.toList()

    /** Content words, for statistics such as conflict detection in research reports (never for support). */
    internal fun words(text: String): List<String> =
        WORDS.findAll(normal(text)).map { it.value }.filter { it.length >= 3 }.toList()

    /**
     * Literal support: [claim] is, token for token, the start of one sentence of one quote, and that quoted sentence
     * adds no negation after it. Unspaced scripts are never decided here (the assessment reads them).
     */
    fun literallyStated(claim: String, quotes: List<String>): Boolean {
        if (CJK.containsMatchIn(claim)) return false
        val said = tokens(claim)
        if (said.size < 2) return false
        return quotes.flatMap { SentenceSplitter.split(it) }.any { sentence ->
            val given = tokens(sentence)
            given.size >= said.size && given.subList(0, said.size) == said &&
                !NEGATION.containsMatchIn(given.drop(said.size).joinToString(" "))
        }
    }

    // ---- assessment verdicts, per turn scope, kept for the reply built after the assessment (memory only, hashed keys;
    // cleared at the start of every chat turn, so no verdict outlives its turn or crosses sessions or temporary chats) --

    private const val MAX = 512
    private val verdicts = object : LinkedHashMap<String, Verdict>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Verdict>?) = size > MAX
    }

    internal fun key(scope: String, claim: String, quotes: List<String>): String {
        val text = scope + "\u0003" + CitedAnswerVerifier.stripMarkers(claim).trim() + "\u0001" + quotes.joinToString("\u0002") { it.trim() }
        return MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    fun verdict(scope: String, claim: String, quotes: List<String>): Verdict? = synchronized(verdicts) { verdicts[key(scope, claim, quotes)] }

    fun remember(scope: String, claim: String, quotes: List<String>, v: Verdict) {
        synchronized(verdicts) { verdicts[key(scope, claim, quotes)] = v }
    }

    internal fun clear() { synchronized(verdicts) { verdicts.clear() } }
}
