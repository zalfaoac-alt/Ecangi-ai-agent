package org.ecangi.agent.iaaa.cite

import kotlinx.coroutines.asContextElement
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
    private val CJK = Regex("[\\p{sc=Han}\\p{sc=Hiragana}\\p{sc=Katakana}\\p{sc=Hangul}]")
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
     * Conservative evidence form (C5 final closure, A): canonical Unicode (NFC) after citation markers are removed,
     * with
     * only layout normalized (runs of white space, the space a removed marker leaves before punctuation, one final
     * full stop). Case, diacritics and vocalization, punctuation, signs, word order and every word are kept. This is
     * separate from [normal] / [tokens], the approximate form used only to find related or conflicting wording.
     */
    private fun evidenceForm(s: String): String =
        Normalizer.normalize(CitedAnswerVerifier.stripMarkers(s), Normalizer.Form.NFC)
            .replace(Regex("\\s+"), " ").replace(Regex(" ([.,;:!?؟،])"), "$1").trim()
            .let { if (it.endsWith(".") && !it.endsWith("..")) it.dropLast(1).trimEnd() else it }

    private fun question(s: String) = s.endsWith("?") || s.endsWith("؟")

    /**
     * Literal support: [claim] is, in its evidence form, the same text as one quoted sentence. A question never
     * establishes an assertion, an attribution is never dropped, and any other difference (paraphrase, translation,
     * a dropped condition or source) is left to the assessment. Unspaced scripts are never decided here.
     */
    fun literallyStated(claim: String, quotes: List<String>): Boolean {
        if (CJK.containsMatchIn(claim)) return false
        val c = evidenceForm(claim)
        if (question(c) || c.split(' ').count { w -> w.any(Char::isLetterOrDigit) } < 2) return false
        return quotes.flatMap { SourceSentence.split(it) }.any { q -> evidenceForm(q).let { !question(it) && it == c } }
    }

    // ---- assessment verdicts, per turn scope, kept for the reply built after the assessment (memory only, hashed
    // keys;
    // cleared at the start of every chat turn, so no verdict outlives its turn or crosses sessions or temporary
    // chats) --

    private const val MAX = 512
    private const val TURNS = 16

    /**
     * C5 Batch 3 (C): the identity of the chat turn being verified. ChatTurn sets a fresh id for every turn (also in a
     * temporary chat) for the whole turn, including review and revision; reply() passes the id the turn returned. Two
     * turns never share a verdict, even with identical or empty tool records. Unset (tests, tools) means "".
     */
    val TURN: ThreadLocal<String> = ThreadLocal()
    fun turnElement(id: String) = TURN.asContextElement(id)

    /** Verdicts per scope (turn id + tool records), the most recent [TURNS] scopes only; each holds at most [MAX]. */
    private val verdicts = object : LinkedHashMap<String, LinkedHashMap<String, Verdict>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LinkedHashMap<String, Verdict>>?) = size > TURNS
    }

    internal fun key(claim: String, quotes: List<String>): String {
        val d = MessageDigest.getInstance("SHA-256")
        fun field(text: String) {
            val bytes = text.toByteArray(Charsets.UTF_8)
            d.update(java.nio.ByteBuffer.allocate(Int.SIZE_BYTES).putInt(bytes.size).array())
            d.update(bytes)
        }
        field(CitedAnswerVerifier.stripMarkers(claim).trim())
        quotes.forEach { field(it.trim()) }
        return d.digest().joinToString("") { "%02x".format(it) }
    }

    fun verdict(scope: String, claim: String, quotes: List<String>): Verdict? =
        synchronized(verdicts) { verdicts[scope]?.get(key(claim, quotes)) }

    fun remember(scope: String, claim: String, quotes: List<String>, v: Verdict) {
        synchronized(verdicts) {
            if (scope.substringBefore(':') in ended) return   // a finished turn never receives a late verdict
            val m = verdicts.getOrPut(scope) { LinkedHashMap() }
            if (m.size < MAX) m[key(claim, quotes)] = v
        }
    }

    /** Recently ended turns (bounded): a verdict arriving after its turn ended is discarded. */
    private val ended = object : LinkedHashSet<String>() {}
    private const val ENDED = 256

    /** Ends a turn (C5 final closure, C): its verdicts are dropped and later ones refused. Not suspending; idempotent. */
    fun forget(turnId: String) {
        if (turnId.isEmpty()) return
        synchronized(verdicts) {
            verdicts.keys.removeAll { it.startsWith("$turnId:") }
            ended.add(turnId)
            if (ended.size > ENDED) ended.remove(ended.first())
        }
    }

    /** Number of turns holding verdicts (lifecycle tests). */
    internal fun liveScopes(): Int = synchronized(verdicts) { verdicts.size }

    internal fun clear() { synchronized(verdicts) { verdicts.clear(); ended.clear() } }
}
