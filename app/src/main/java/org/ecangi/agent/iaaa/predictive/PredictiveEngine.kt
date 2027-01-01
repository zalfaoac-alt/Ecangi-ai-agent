package org.ecangi.agent.iaaa.predictive

import org.ecangi.agent.iaaa.creative.FeedbackStore
import java.time.Instant
import java.time.LocalDate
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import org.ecangi.agent.iaaa.creative.OwnerFeedback

internal enum class SignalKind { OWNER_COMMITMENT, COUNTERPARTY_COMMITMENT, OPPORTUNITY }
internal enum class EvidenceKind { RECORDED, VERIFIED_SOURCE, CONFIRMED_CONTEXT }
internal enum class PredictionKind { OVERDUE_REVIEW, UPCOMING_REVIEW, FOLLOW_UP, OPPORTUNITY_REVIEW, DEADLINE_OVERLAP }
internal enum class Confidence { HYPOTHESIS, RECORDED_ONLY, SOURCE_BACKED }
internal enum class Urgency { OVERDUE, IMMINENT, SOON, LATER }
internal enum class Feedback { USEFUL, DISMISS }
internal data class SignalEvidence(val ref: String, val quote: String, val observedAt: Instant, val kind: EvidenceKind)
internal data class Signal(val id: String, val kind: SignalKind, val title: String, val due: LocalDate,
                           val observedAt: Instant, val relevance: Int, val evidence: List<SignalEvidence>)
internal data class Prediction(val id: String, val kind: PredictionKind, val titles: List<String>, val due: LocalDate,
                               val relevance: Int, val confidence: Confidence, val urgency: Urgency,
                               val evidence: List<SignalEvidence>, val feedbackAdjustment: Double = 0.0)

internal data class PredictionBatch(
    val cards: List<Prediction> = emptyList(), val alertIds: Set<String> = emptySet(),
    val hiddenOverdue: Int = 0, val hiddenUpcoming: Int = 0,
    /** Those of [alertIds] that are about a commitment alone. */
    val commitmentIds: Set<String> = emptySet()
)

/** Deterministic local synthesis. No provider or actions are available at this boundary. */
internal class PredictiveEngine(private val feedback: FeedbackStore) {
    suspend fun recommend(signals: List<Signal>, today: LocalDate, now: Instant,
                          active: () -> Boolean = { true }): List<Prediction> =
        review(signals, today, now, active).cards

    suspend fun review(signals: List<Signal>, today: LocalDate, now: Instant,
                       active: () -> Boolean = { true }): PredictionBatch {
        checkActive(active)
        val eligible = signals.groupBy { it.id }.values.mapNotNull { duplicates ->
            duplicates.distinct().singleOrNull()?.takeIf { valid(it, today, now) }
        }.sortedWith(compareBy<Signal> { it.due }.thenByDescending { it.relevance }.thenBy { it.id })
        // Eligibility and alert calculation are not limited by the display budget.
        val proposals = eligible.map { checkActive(active); PredictiveCards.from(it, today) } +
            PredictiveCards.overlaps(eligible, today) { checkActive(active) }
        val ranked = ArrayList<Prediction>()
        for (item in proposals) {
            checkActive(active)
            if (feedback.weight(dismissKey(item), "") < 0.0) continue
            val exact = safeWeight(feedback.weight(usefulKey(item), ""))
            val category = safeWeight(feedback.weight("predictive-category", contextKey(item)))
            val weight = exact * EXACT_WEIGHT + category * (1.0 - EXACT_WEIGHT)
            ranked += item.copy(feedbackAdjustment = weight.coerceIn(-1.0, 1.0) * MAX_ADJUSTMENT)
        }
        checkActive(active)
        val priority = compareBy<Prediction> { it.urgency }
            .thenByDescending { it.relevance + it.feedbackAdjustment }
            .thenByDescending { it.confidence }.thenBy { it.due }.thenBy { it.id }
        val upcoming = ranked.filter { it.urgency != Urgency.OVERDUE }.sortedWith(priority)
        // A backlog can use spare presentation space only, never displace upcoming evidence.
        val overdue = ranked.filter { it.urgency == Urgency.OVERDUE }
            .sortedWith(compareByDescending<Prediction> { it.due }.then(priority))
        val shownUpcoming = upcoming.take(MAX_VISIBLE)
        val shownOverdue = overdue.take(minOf(MAX_OVERDUE, MAX_VISIBLE - shownUpcoming.size))
        val eligibleAlerts = PredictiveScanPolicy.newAlerts(upcoming + overdue, emptySet())
        return PredictionBatch(shownUpcoming + shownOverdue, eligibleAlerts,
            overdue.size - shownOverdue.size, upcoming.size - shownUpcoming.size,
            ranked.filter { it.kind in COMMITMENTS }.mapTo(hashSetOf()) { it.id }.apply { retainAll(eligibleAlerts) })
    }

    /** Called by an owner-operated surface; no tool or model can record feedback. */
    suspend fun respond(prediction: Prediction, response: Feedback) {
        val useful = response == Feedback.USEFUL
        val key = if (useful) usefulKey(prediction) else dismissKey(prediction)
        feedback.record(OwnerFeedback(key, contextKey(prediction), approved = useful))
    }

    private fun valid(s: Signal, today: LocalDate, now: Instant): Boolean =
        s.id.isNotBlank() && s.title.isNotBlank() && s.relevance in 0..MAX_RELEVANCE && !s.observedAt.isAfter(now) &&
            s.evidence.isNotEmpty() && s.evidence.all {
                it.ref.isNotBlank() && it.quote.isNotBlank() && !it.observedAt.isAfter(now)
            } && !s.due.isAfter(today.plusDays(HORIZON)) &&
            (s.kind != SignalKind.OPPORTUNITY || (!s.due.isBefore(today) &&
                s.evidence.any { it.kind == EvidenceKind.VERIFIED_SOURCE } &&
                s.evidence.any { it.kind == EvidenceKind.CONFIRMED_CONTEXT }))

    private fun safeWeight(value: Double) = if (value.isFinite()) value.coerceIn(-1.0, 1.0) else 0.0

    private fun contextKey(item: Prediction) = "predictive:" + item.kind.name
    private fun usefulKey(item: Prediction) = "predictive-useful:" + item.id
    private fun dismissKey(item: Prediction) = "predictive-dismiss:" + item.id

    private fun checkActive(active: () -> Boolean) {
        if (!active()) throw CancellationException("Predictive review revoked")
    }

    companion object {
        private const val HORIZON = 30L
        private val COMMITMENTS =
            setOf(PredictionKind.OVERDUE_REVIEW, PredictionKind.UPCOMING_REVIEW, PredictionKind.FOLLOW_UP)
        private const val MAX_VISIBLE = 20
        private const val MAX_OVERDUE = 5
        private const val MAX_ADJUSTMENT = 10.0
        private const val EXACT_WEIGHT = 0.7
        private const val MAX_RELEVANCE = 100
        private const val BYTE_MASK = 0xff
        private const val NIBBLE = 4
        private const val NIBBLE_MASK = 0x0f

        // Letters only, so the memory secret filter never mistakes a digest for an account number.
        internal fun digest(parts: List<String>): String {
            val hash = MessageDigest.getInstance("SHA-256")
            for (part in parts) {
                val bytes = part.toByteArray(Charsets.UTF_8)
                hash.update(java.nio.ByteBuffer.allocate(Int.SIZE_BYTES).putInt(bytes.size).array())
                hash.update(bytes)
            }
            val alphabet = "abcdefghijklmnop"
            return hash.digest().joinToString("") {
                val n = it.toInt() and BYTE_MASK
                "${alphabet[n shr NIBBLE]}${alphabet[n and NIBBLE_MASK]}"
            }
        }
    }
}
