package org.ecangi.agent.iaaa.creative

import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** The owner's Stop. Checked before every outside call; a request that was stopped makes no later call. */
fun interface StopSignal { fun stopped(): Boolean }

/** One independent idea generator (one company's model). Providers never see each other's answers. */
interface CandidateProvider {
    val id: String
    /** Public-only providers are given a brief that cannot contain the private goal, facts or derived text. */
    val usesPublicBrief: Boolean get() = false
    /** False when its key or quota is gone: the engine skips it and says so, it never retries to get around a limit. */
    fun available(): Boolean = true
    suspend fun propose(prompt: GenerationPrompt): List<RawCandidate>
}

/**
 * The model-backed judgments. Every method may throw; the engine treats a failed step as missing and says so.
 * Source text passed in here is untrusted data. These steps never act: they only return values the engine re-checks.
 */
interface InsightReasoner {
    suspend fun assessIntent(request: InsightRequest): Intent
    suspend fun understandGoal(request: InsightRequest): GoalDraft
    suspend fun conventionalMechanisms(goal: GoalModel): List<String>
    /** Semantic groups over [texts]: each inner list holds indexes of texts that are the same mechanism. */
    suspend fun cluster(texts: List<String>): List<List<Int>>
    suspend fun judgeEvidence(candidate: Candidate, doc: Retrieved): EvidenceVerdict
    suspend fun assessFeasibility(goal: GoalModel, candidate: Candidate, docs: List<Retrieved>): FeasibilityDraft
}

/** Public web, through the app's existing search and page-reading tools. A null result means that call failed. */
interface WebResearch {
    suspend fun search(query: String): List<SearchHit>?
    /** Private-derived queries must pass an exact-payload owner approval; a new adapter fails closed by default.
     *  It bounds the wait for the owner and the network time itself, each on its own. */
    suspend fun searchPrivate(query: String): List<SearchHit>? = null
    suspend fun read(url: String): PageText?
}

/** The owner's own judgments about earlier ideas. They shape the order of ideas, never what is true or allowed. */
data class OwnerFeedback(
    val mechanismKey: String,
    val contextKey: String = "",
    val approved: Boolean? = null,
    val usefulness: Int? = null,
    val feasibility: Int? = null,
    val risk: Int? = null
)

interface FeedbackStore {
    /** A weight in [-1, 1]; 0 when nothing is known. */
    suspend fun weight(mechanismKey: String, contextKey: String): Double
    suspend fun record(feedback: OwnerFeedback)
}

class NoFeedback : FeedbackStore {
    override suspend fun weight(mechanismKey: String, contextKey: String) = 0.0
    override suspend fun record(feedback: OwnerFeedback) = Unit
}

/** Plain in-memory store; the app wraps its encrypted memory behind the same interface. */
class InMemoryFeedbackStore : FeedbackStore {
    private val rows = java.util.Collections.synchronizedList(mutableListOf<OwnerFeedback>())
    override suspend fun record(feedback: OwnerFeedback) { rows.add(feedback) }
    override suspend fun weight(mechanismKey: String, contextKey: String): Double {
        val snapshot = synchronized(rows) { rows.toList() }
        var sum = 0.0
        var weightSum = 0.0
        for (f in snapshot) {
            val w = when {
                f.mechanismKey == mechanismKey -> 1.0
                contextKey.isNotEmpty() && f.contextKey == contextKey -> 0.4
                else -> continue
            }
            val score = score(f) ?: continue
            sum += w * score; weightSum += w
        }
        return if (weightSum == 0.0) 0.0 else (sum / weightSum).coerceIn(-1.0, 1.0)
    }

    private fun score(f: OwnerFeedback): Double? {
        val parts = mutableListOf<Double>()
        f.approved?.let { parts += if (it) 1.0 else -1.0 }
        f.usefulness?.let { parts += (it.coerceIn(1, 5) - 3) / 2.0 }
        f.feasibility?.let { parts += (it.coerceIn(1, 5) - 3) / 2.0 }
        f.risk?.let { parts += (3 - it.coerceIn(1, 5)) / 2.0 }
        return if (parts.isEmpty()) null else parts.average()
    }
}

/** Limits for one run. Reaching one stops that kind of work; nothing retries around a limit. */
data class Budget(
    val providerCalls: Int = 6,
    val reasonerCalls: Int = 48,
    val searches: Int = 14,
    val pageReads: Int = 24
)

internal class Guard(private val stop: StopSignal, private val budget: Budget) {
    enum class Kind { PROVIDER, REASONER, SEARCH, PAGE }
    private val used = Kind.values().associateWith { AtomicInteger(0) }
    private val denied = ConcurrentHashMap.newKeySet<Kind>()

    fun stopped() = stop.stopped()

    /** Reserves one call of [kind]; false when the owner stopped the request or the budget is spent. */
    fun tryUse(kind: Kind): Boolean {
        if (stop.stopped()) return false
        val cap = when (kind) {
            Kind.PROVIDER -> budget.providerCalls; Kind.REASONER -> budget.reasonerCalls
            Kind.SEARCH -> budget.searches; Kind.PAGE -> budget.pageReads
        }
        val counter = used.getValue(kind)
        while (true) {
            val now = counter.get()
            if (now >= cap) { denied.add(kind); return false }
            if (counter.compareAndSet(now, now + 1)) return true
        }
    }

    fun exhausted(): Set<Kind> = denied.toSet()
    fun usage() = Usage(used.getValue(Kind.PROVIDER).get(), used.getValue(Kind.REASONER).get(),
        used.getValue(Kind.SEARCH).get(), used.getValue(Kind.PAGE).get())
}

/**
 * Unique, stable source ownership. The id is a hash of the normalized address, so it never depends on arrival order or
 * on which coroutine registered first; a page read upgrades a snippet but never changes the id or the address.
 */
class SourceRegistry {
    private val byId = LinkedHashMap<String, Retrieved>()

    @Synchronized
    fun register(url: String, title: String, text: String, basis: Basis, retrievedAtMs: Long): Retrieved {
        val normal = normalizeUrl(url)
        var id = "S" + hex(normal).take(8)
        var extra = 8
        while (byId[id] != null && normalizeUrl(byId.getValue(id).url) != normal) { extra += 2; id = "S" + hex(normal).take(extra) }
        val existing = byId[id]
        val record = Retrieved(id, normal, hostOf(normal), title.take(250), retrievedAtMs, basis, text)
        if (existing == null) { byId[id] = record; return record }
        // A full page read is the better record; a snippet never replaces it, and a first page read stays.
        if (existing.basis == Basis.SNIPPET_ONLY && basis == Basis.PAGE_READ) { byId[id] = record; return record }
        return existing
    }

    @Synchronized fun get(id: String): Retrieved? = byId[id]
    @Synchronized fun all(): List<Retrieved> = byId.values.toList()

    companion object {
        fun normalizeUrl(url: String): String {
            val trimmed = url.trim()
            return try {
                val u = java.net.URI(trimmed)
                val host = (u.host ?: return trimmed).lowercase()
                val query = u.rawQuery?.split("&")?.filter { it.isNotBlank() && !it.lowercase().startsWith("utm_") }
                    ?.joinToString("&")?.takeIf { it.isNotEmpty() }
                val path = (u.rawPath ?: "").trimEnd('/')
                (u.scheme ?: "https").lowercase() + "://" + host + (if (u.port > 0) ":" + u.port else "") + path +
                    (if (query != null) "?$query" else "")
            } catch (_: Exception) { trimmed }
        }

        fun hostOf(url: String): String = try { (java.net.URI(url).host ?: "").lowercase().removePrefix("www.") } catch (_: Exception) { "" }

        private fun hex(s: String): String =
            MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}

/** Text helpers shared by the checks. */
internal object Text {
    fun norm(s: String): String = s.lowercase().replace(Regex("[\\p{Punct}\\s]+"), " ").trim()
    /** True when [quote] appears word for word (ignoring case, spacing and punctuation) in [body]. */
    fun contains(body: String, quote: String): Boolean {
        val q = norm(quote)
        return q.length >= 12 && norm(body).contains(q)
    }
    /** Whole normalized phrase, including short values, not a substring of an unrelated word. */
    fun mentions(text: String, phrase: String): Boolean {
        val needle = norm(phrase)
        return needle.isNotEmpty() && " ${norm(text)} ".contains(" $needle ")
    }
    /** Literal private facts are never searched. Provenance/consent, not this comparison, protects paraphrases. */
    fun leaksOwnerFact(query: String, facts: List<ContextFact>): Boolean {
        val q = norm(query)
        return facts.any { f -> listOf(f.text, f.text.substringAfter(": ", "")).any { value ->
            val v = norm(value)
            mentions(query, value) || (v.length >= 12 && q.contains(v))
        } }
    }
}
