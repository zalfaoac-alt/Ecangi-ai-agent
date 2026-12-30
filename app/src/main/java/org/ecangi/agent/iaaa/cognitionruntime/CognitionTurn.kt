package org.ecangi.agent.iaaa.cognitionruntime

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.StructuredReplyScope
import org.ecangi.agent.iaaa.ask
import org.ecangi.agent.iaaa.creative.InsightOutcome
import org.ecangi.agent.iaaa.creative.Status
import org.ecangi.agent.iaaa.deepmemory.SecretFilter
import org.ecangi.agent.iaaa.discovery.Hypothesis
import org.ecangi.agent.iaaa.discovery.InsightBridge
import org.ecangi.agent.iaaa.improve.StrategySettings
import org.ecangi.agent.iaaa.metacog.Verdict
import org.ecangi.agent.iaaa.metacog.ReasonContext
import org.json.JSONArray
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** The real foreground turn owns every receipt; no static state, no model-supplied session or project ID. */
internal class CognitionTurn(val provider: LLMProvider, val ownerText: String?,
                             val reasonContext: ReasonContext = ReasonContext.EMPTY, private val origin: () -> Boolean) :
    AbstractCoroutineContextElement(Key) {
    private val taken = mutableSetOf<String>()
    private val awaitingPrerequisite = mutableSetOf<String>()
    data class ReasonEvidence(val verdict: Verdict, val decisiveChecks: Int, val refuted: Int) {
        init { require(decisiveChecks >= 0 && refuted in 0..decisiveChecks) }
    }
    @Volatile var reasonEvidence: ReasonEvidence? = null
        private set
    val verdict get() = reasonEvidence?.verdict
    @Volatile var proposal: StrategySettings? = null
        private set
    private var insights: List<Hypothesis> = emptyList()

    fun current() = origin()
    @Synchronized fun claim(name: String): Boolean {
        if (!origin() || name in taken || name in awaitingPrerequisite && !prerequisiteNow(name)) return false
        awaitingPrerequisite.remove(name)
        return taken.add(name)
    }

    private fun prerequisiteNow(name: String): Boolean = when (name) {
        CognitionModule.IMPROVE -> (reasonEvidence?.refuted ?: 0) > 0
        CognitionModule.DISCOVER -> insights.isNotEmpty() || proposal != null
        else -> false
    }

    /** Release only a proven pre-execution refusal; never release a completed, stopped, or failed write. */
    @Synchronized fun deferMissingPrerequisite(name: String, code: String) {
        val deferred = name == CognitionModule.IMPROVE && code == "NO_ELIGIBLE_WEAKNESS_IN_SCOPE" ||
            name == CognitionModule.DISCOVER && code == "NO_CURRENT_TYPED_HYPOTHESIS"
        if (deferred && taken.remove(name)) awaitingPrerequisite.add(name)
    }

    /** One generic read-dedup slot before typed evidence arrives, a second slot after it arrives. */
    @Synchronized fun discoveryDedupSuffix(): String = if (prerequisiteNow(CognitionModule.DISCOVER)) ":ready" else ":waiting"
    @Synchronized fun recordReason(v: Verdict, decisive: Int = 0, refuted: Int = 0) {
        if (origin()) reasonEvidence = ReasonEvidence(v, decisive, refuted)
    }
    @Synchronized fun recordProposal(s: StrategySettings?) { if (origin()) proposal = s }

    /** Only typed results from the existing Insight Engine in this very turn; never JSON supplied by the model. */
    @Synchronized fun recordInsights(outcome: InsightOutcome) {
        if (!origin() || outcome.status != Status.COMPLETE && outcome.status != Status.PARTIAL) {
            insights = emptyList()
            return
        }
        insights = outcome.items.take(MAX_IDEAS).mapIndexedNotNull { index, item ->
            val h = InsightBridge.hypothesis("insight-$index", item, null)
            if (SecretFilter.isSecret(h.statement) || h.sources.any(SecretFilter::isSecret)) null else h
        }
    }

    @Synchronized fun hypotheses(): List<Hypothesis> = insights.map { it.copy(sources = it.sources.toList()) }
    companion object Key : CoroutineContext.Key<CognitionTurn> {
        private const val MAX_IDEAS = 12
    }
}

/** Inner calls use the parent's provider and the central ModelGate. No tools, no second transport or credentials. */
internal class CognitiveProvider(
    private val parent: LLMProvider, private val allowed: () -> Boolean, private val maximum: Int = 3
) : LLMProvider {
    private var used = 0
    override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
        check(tools.length() == 0 && toolChoice == "none")
        if (!allowed()) throw CancellationException("Cognition permit expired")
        check(used < maximum) { "Cognition model-call limit" }
        used++
        val reply = withContext(StructuredReplyScope()) { parent.ask(messages, tools, toolChoice) }
        if (!allowed()) throw CancellationException("Cognition result arrived after stop")
        return reply
    }
}
