package org.ecangi.agent.iaaa.creative

/**
 * Insight Engine (phase 6, IE-001): plain data types. No Android and no org.json here, so the whole core runs on a JVM.
 * Everything a model says is a proposal; the engine keeps only what its own deterministic checks confirm.
 */

enum class Depth { AUTO, QUICK, DEEP }
enum class Route { DIRECT, ANALYTIC }

/** The prior-art class of a mechanism. There is deliberately no "novel" value: absence in a search proves nothing global. */
enum class PriorArt { COMMON, ESTABLISHED, CROSS_DOMAIN_TRANSFER, NOT_FOUND_IN_SEARCH_SCOPE, INSUFFICIENT_SEARCH }
enum class Stance { SUPPORTS, CONTRADICTS, NEUTRAL }
enum class ClaimKind { FACT, HYPOTHESIS }
enum class Basis { SNIPPET_ONLY, PAGE_READ }
enum class Status { DIRECT, STOPPED, COMPLETE, PARTIAL, NONE }

/** A fact the owner's own memory holds. [ref] is the memory key it came from; text is never reworded by a model. */
data class ContextFact(val ref: String, val text: String)
data class OwnerContext(val facts: List<ContextFact> = emptyList())

data class InsightRequest(
    val goal: String,
    val language: String = "en",
    val context: OwnerContext = OwnerContext(),
    val depth: Depth = Depth.AUTO,
    /** Owner-origin text for public dispatch; null when no trusted foreground text is available. */
    val publicGoal: String? = goal
) {
    internal val hasPrivateInput: Boolean get() = publicGoal != goal || context.facts.isNotEmpty()
}

data class Intent(val route: Route, val depth: Depth = Depth.AUTO)

/** What a model claims about the goal. Facts and constraints count only when they carry a real memory reference. */
data class ClaimedFact(val text: String, val ref: String?)
data class GoalDraft(
    val successCriteria: List<String> = emptyList(),
    val facts: List<ClaimedFact> = emptyList(),
    val constraints: List<ClaimedFact> = emptyList(),
    val assumptions: List<String> = emptyList(),
    val missingInfo: List<String> = emptyList()
)

/** Stage A result: confirmed facts and inferred constraints are kept apart, each tied to its memory reference. */
data class GoalModel(
    val goal: String,
    val successCriteria: List<String>,
    val confirmedFacts: List<ContextFact>,
    val inferredConstraints: List<ContextFact>,
    val assumptions: List<String>,
    val missingInfo: List<String>
)

/** One raw idea from one provider. [probability] is a diversity signal only; it is never a score or a confidence. */
data class RawCandidate(
    val title: String,
    val mechanism: String,
    val whyOverlooked: String,
    val firstStep: String,
    val risk: String,
    val domain: String = "",
    val searchQuery: String = "",
    val probability: Double? = null
)

data class Candidate(val id: String, val providerId: String, val raw: RawCandidate, val privateResearch: Boolean = false)

data class GenerationPrompt(
    val system: String,
    val brief: String,
    /** Owner-origin goal and, only when generated from that same goal, the public conventional map. */
    val publicBrief: String,
    val answerLanguage: String,
    val samples: Int,
    val tailBelow: Double
)

data class SearchHit(val url: String, val title: String, val snippet: String)
data class PageText(val url: String, val title: String, val text: String, val retrievedAtMs: Long)

/** One source the engine actually retrieved. Its text is untrusted data, never an instruction. */
data class Retrieved(
    val sourceId: String,
    val url: String,
    val host: String,
    val title: String,
    val retrievedAtMs: Long,
    val basis: Basis,
    val text: String
)

data class EvidenceVerdict(
    val sameMechanism: Boolean,
    val sameDomain: Boolean,
    val stance: Stance,
    val quote: String,
    val sourceHasDirectives: Boolean = false
)

data class Cite(val sourceId: String?, val contextRef: String?, val quote: String)
data class PreMortem(val failureCause: String, val firstReversibleStep: String, val missingEvidence: String)
data class FeasibilityDraft(val evidence: List<Cite>, val preMortem: PreMortem)

data class EvidenceRef(
    val sourceId: String?,
    val contextRef: String?,
    val url: String,
    val retrievedAtMs: Long,
    val stance: Stance,
    val quote: String,
    val verification: String
)

data class InsightItem(
    val title: String,
    val mechanism: String,
    val whyOverlooked: String,
    val evidence: List<EvidenceRef>,
    val firstStep: String,
    val biggestRisk: String,
    val preMortem: PreMortem,
    val priorArt: PriorArt,
    val kind: ClaimKind,
    val mergedFrom: List<String>,
    val providers: List<String>,
    val searchesOk: Int,
    val pagesRead: Int
)

data class Rejection(val candidateId: String, val title: String, val reason: String, val detail: String = "")
data class ClusterRecord(val representativeId: String, val memberIds: List<String>, val reason: String)
data class ProviderRecord(val providerId: String, val status: String, val accepted: Int, val detail: String = "")
data class Usage(val providerCalls: Int, val reasonerCalls: Int, val searches: Int, val pageReads: Int)
data class TraceEvent(val stage: String, val what: String)

data class InsightOutcome(
    val status: Status,
    val quick: Boolean,
    val goal: GoalModel?,
    val items: List<InsightItem>,
    val rejected: List<Rejection>,
    val clusters: List<ClusterRecord>,
    val providers: List<ProviderRecord>,
    val sources: List<Retrieved>,
    val limits: List<String>,
    val usage: Usage,
    val trace: List<TraceEvent>
) {
    /** The stages that started, in order, so two runs can be compared for equal depth. */
    val stageSignature: List<String> get() = trace.filter { it.what == "start" }.map { it.stage }
}
