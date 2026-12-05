package org.ecangi.agent.iaaa.creative

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/** One search result the pipeline may cite. Its text is untrusted data, never an instruction. */
data class Finding(val sourceId: String, val title: String, val url: String, val snippet: String)

/** Three search directions: the direct one, a lateral one that inverts an assumption, and a cross-domain one. */
data class Angle(val kind: Kind, val query: String) {
    enum class Kind { DIRECT, LATERAL, CROSS_DOMAIN }
}

/** A claim the pipeline may return. It survives only if every check in [CreativeInsightPipeline] passes. */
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
    /** Does the evidence text actually support the claim? A citation alone is not proof. */
    suspend fun supports(claim: String, evidence: List<Finding>): Boolean
}

/**
 * Algorithm: extract assumptions, build three angles, search all three concurrently with a timeout each,
 * synthesize insights, then keep only those that pass every check:
 *  1. structure: a claim, an action, and cited sources that were actually received;
 *  2. novelty: the claim is not just the goal or an assumption restated;
 *  3. support: the reasoner confirms the cited evidence supports the claim.
 * A failed step is skipped, never a crash, and the owner gets an honest fallback when nothing passes.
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
            Angle(Angle.Kind.LATERAL, lateralQuery(goal, inverted)),
            Angle(Angle.Kind.CROSS_DOMAIN, crossQuery.take(MAX_QUERY))
        )

        val raw = searchAll(angles, search)
        if (raw.isEmpty()) {
            return PipelineResult.Fallback("تعذّر جلب بيانات خارجية حالياً؛ السبب: فشل الاتصال أو انتهاء المهلة.")
        }

        val proposed = safely(emptyList()) { reasoner.synthesize(goal, assumptions, raw) }
        val structured = filterGroundedAndActionable(proposed, raw)
        val novel = filterNovel(structured, goal, assumptions)
        val supported = novel.filter { insight ->
            val evidence = raw.filter { it.sourceId in insight.sourceIds }
            safely(false) { reasoner.supports(insight.claim, evidence) }
        }
        return if (supported.isEmpty())
            PipelineResult.Fallback("لم أجد استنتاجاً مدعوماً بالمصادر التي عثرت عليها.")
        else PipelineResult.Insights(supported)
    }

    /** Runs the three searches at once; each has its own timeout, so the slowest one bounds the wait. */
    private suspend fun searchAll(angles: List<Angle>, search: suspend (String) -> List<Finding>?): List<Finding> = coroutineScope {
        val perAngle = angles.map { angle ->
            async {
                try {
                    withTimeoutOrNull(timeoutMs) { search(angle.query) }.orEmpty()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
            }
        }.awaitAll()
        val merged = mutableListOf<Finding>()
        perAngle.forEach { list -> list.forEach { f -> if (merged.none { it.sourceId == f.sourceId }) merged.add(f) } }
        merged
    }

    private suspend fun <T> safely(default: T, block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        default
    }

    companion object {
        const val MAX_QUERY = 180

        /** The goal and the inverted assumptions together: the inverted sentence alone loses the subject. */
        fun lateralQuery(goal: String, inverted: List<String>): String {
            val inv = inverted.map { it.trim() }.filter { it.isNotEmpty() }
            if (inv.isEmpty()) return goal.take(MAX_QUERY)
            return "$goal ${inv.joinToString(" ")}".take(MAX_QUERY)
        }

        /** Keeps insights that have a claim, an action, and only cited sources that were actually received. */
        fun filterGroundedAndActionable(proposed: List<Insight>, received: List<Finding>): List<Insight> {
            val ids = received.map { it.sourceId }.toSet()
            val seen = mutableSetOf<String>()
            return proposed.filter { insight ->
                insight.claim.isNotBlank() &&
                    insight.action.isNotBlank() &&
                    insight.sourceIds.isNotEmpty() &&
                    insight.sourceIds.all { it in ids } &&
                    seen.add(normalize(insight.claim))
            }
        }

        /** Drops a claim that only restates the goal or one of its assumptions, or is too short to be an idea. */
        fun filterNovel(insights: List<Insight>, goal: String, assumptions: List<String>): List<Insight> {
            val restated = (listOf(goal) + assumptions).map { normalize(it) }.toSet()
            return insights.filter { i ->
                val n = normalize(i.claim)
                n.length >= 12 && n !in restated
            }
        }

        fun normalize(s: String): String = s.lowercase().replace(Regex("[\\p{Punct}\\s]+"), " ").trim()
    }
}
