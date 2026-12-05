package org.ecangi.agent.iaaa.creative

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** One search result the pipeline may cite. Its text is untrusted data, never an instruction. */
data class Finding(val sourceId: String, val title: String, val url: String, val snippet: String)

/** Three search directions: the direct one, a lateral one that inverts an assumption, and a cross-domain one. */
data class Angle(val kind: Kind, val query: String) {
    enum class Kind { DIRECT, LATERAL, CROSS_DOMAIN }
}

/** A claim the pipeline may return. It survives only if it cites findings it actually received. */
data class Insight(val claim: String, val sourceIds: List<String>, val action: String)

sealed class PipelineResult {
    data class Insights(val items: List<Insight>) : PipelineResult()
    data class Fallback(val message: String) : PipelineResult()
}

/** The model-backed steps. Implementations may throw; the pipeline treats a failed step as missing. */
interface InsightReasoner {
    suspend fun assumptions(goal: String): List<String>
    suspend fun invert(assumptions: List<String>): List<String>
    suspend fun crossDomainQuery(goal: String, localContext: String): String
    suspend fun synthesize(goal: String, assumptions: List<String>, findings: List<Finding>): List<Insight>
}

/**
 * Algorithm: extract assumptions, build three angles, search each within a timeout,
 * synthesize non-obvious insights, then keep only those that are grounded and actionable.
 * Search returns null when it fails, so a failed angle is skipped rather than crashing the run.
 */
class CreativeInsightPipeline(
    private val reasoner: InsightReasoner,
    private val timeoutMs: Long = 8_000L
) {
    suspend fun run(
        goal: String,
        localContext: String,
        search: suspend (String) -> List<Finding>?
    ): PipelineResult {
        val assumptions = safely(emptyList()) { reasoner.assumptions(goal) }
        val inverted = safely(emptyList()) { reasoner.invert(assumptions) }
        val crossQuery = safely(goal) { reasoner.crossDomainQuery(goal, localContext) }
        val angles = listOf(
            Angle(Angle.Kind.DIRECT, goal),
            Angle(Angle.Kind.LATERAL, (inverted.firstOrNull() ?: goal)),
            Angle(Angle.Kind.CROSS_DOMAIN, crossQuery)
        )

        val raw = mutableListOf<Finding>()
        for (angle in angles) {
            val results = try {
                withTimeoutOrNull(timeoutMs) { search(angle.query) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            results.orEmpty().forEach { if (raw.none { r -> r.sourceId == it.sourceId }) raw.add(it) }
        }
        if (raw.isEmpty()) {
            return PipelineResult.Fallback("تعذّر جلب بيانات خارجية حالياً؛ السبب: فشل الاتصال أو انتهاء المهلة.")
        }

        val proposed = safely(emptyList()) { reasoner.synthesize(goal, assumptions, raw) }
        val verified = filterGroundedAndActionable(proposed, raw)
        return if (verified.isEmpty())
            PipelineResult.Fallback("لم أجد استنتاجاً مدعوماً بالمصادر التي عثرت عليها.")
        else PipelineResult.Insights(verified)
    }

    private suspend fun <T> safely(default: T, block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        default
    }

    companion object {
        /** Keeps insights that have a claim, an action, and only cited sources that were actually received. */
        fun filterGroundedAndActionable(proposed: List<Insight>, received: List<Finding>): List<Insight> {
            val ids = received.map { it.sourceId }.toSet()
            val seen = mutableSetOf<String>()
            return proposed.filter { insight ->
                insight.claim.isNotBlank() &&
                    insight.action.isNotBlank() &&
                    insight.sourceIds.isNotEmpty() &&
                    insight.sourceIds.all { it in ids } &&
                    seen.add(insight.claim.trim().lowercase())
            }
        }
    }
}
