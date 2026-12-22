package org.ecangi.agent.iaaa.predictive

import org.ecangi.agent.iaaa.creative.FeedbackStore
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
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
    val hiddenOverdue: Int = 0, val hiddenUpcoming: Int = 0
)

/** Deterministic local synthesis. No provider or actions are available at this boundary. */
internal class PredictiveEngine(private val feedback: FeedbackStore) {
    suspend fun recommend(signals: List<Signal>, today: LocalDate, now: Instant,
                          active: () -> Boolean = { true }): List<Prediction> = review(signals, today, now, active).cards

    suspend fun review(signals: List<Signal>, today: LocalDate, now: Instant,
                       active: () -> Boolean = { true }): PredictionBatch {
        checkActive(active)
        val eligible = signals.groupBy { it.id }.values.mapNotNull { duplicates ->
            duplicates.distinct().singleOrNull()?.takeIf { valid(it, today, now) }
        }.sortedWith(compareBy<Signal> { it.due }.thenByDescending { it.relevance }.thenBy { it.id })
        // Eligibility and alert calculation are not limited by the display budget.
        val proposals = eligible.map { checkActive(active); from(it, today) } + overlaps(eligible, today, active)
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
            overdue.size - shownOverdue.size, upcoming.size - shownUpcoming.size)
    }

    /** Called by an owner-operated surface; no tool or model can record feedback. */
    suspend fun respond(prediction: Prediction, response: Feedback) {
        when (response) {
            Feedback.USEFUL -> feedback.record(OwnerFeedback(usefulKey(prediction), contextKey(prediction), approved = true))
            Feedback.DISMISS -> feedback.record(OwnerFeedback(dismissKey(prediction), contextKey(prediction), approved = false))
        }
    }

    private fun valid(s: Signal, today: LocalDate, now: Instant): Boolean =
        s.id.isNotBlank() && s.title.isNotBlank() && s.relevance in 0..100 && !s.observedAt.isAfter(now) &&
            s.evidence.isNotEmpty() && s.evidence.all {
                it.ref.isNotBlank() && it.quote.isNotBlank() && !it.observedAt.isAfter(now)
            } && !s.due.isAfter(today.plusDays(HORIZON)) &&
            (s.kind != SignalKind.OPPORTUNITY || (!s.due.isBefore(today) &&
                s.evidence.any { it.kind == EvidenceKind.VERIFIED_SOURCE } &&
                s.evidence.any { it.kind == EvidenceKind.CONFIRMED_CONTEXT }))

    private fun from(s: Signal, today: LocalDate): Prediction {
        val kind = when (s.kind) {
            SignalKind.OPPORTUNITY -> PredictionKind.OPPORTUNITY_REVIEW
            SignalKind.COUNTERPARTY_COMMITMENT -> PredictionKind.FOLLOW_UP
            SignalKind.OWNER_COMMITMENT -> if (s.due.isBefore(today)) PredictionKind.OVERDUE_REVIEW
                else PredictionKind.UPCOMING_REVIEW
        }
        val confidence = if (s.evidence.any { it.kind == EvidenceKind.VERIFIED_SOURCE })
            Confidence.SOURCE_BACKED else Confidence.RECORDED_ONLY
        return make(kind, listOf(s), s.due, s.relevance, confidence, today)
    }

    /** Close dates establish a potential planning conflict, not actual causal dependence or failure. */
    private fun overlaps(signals: List<Signal>, today: LocalDate, active: () -> Boolean): List<Prediction> {
        val obligations = signals.filter { it.kind == SignalKind.OWNER_COMMITMENT && !it.due.isBefore(today) }
        val bestByDate = signals.filter { it.kind == SignalKind.OPPORTUNITY }.groupBy { it.due }
            .mapValues { (_, sameDate) ->
                sameDate.minWithOrNull(compareByDescending<Signal> { it.relevance }.thenBy { it.id })
            }
        return obligations.mapNotNull { duty ->
            checkActive(active)
            // A bounded date lookup preserves the same closest-day/relevance/id tie-break without a cross-product.
            (-OVERLAP_DAYS..OVERLAP_DAYS).mapNotNull { bestByDate[duty.due.plusDays(it)] }
                .minWithOrNull(compareBy<Signal> { kotlin.math.abs(ChronoUnit.DAYS.between(duty.due, it.due)) }
                    .thenByDescending { it.relevance }.thenBy { it.id })?.let { opportunity ->
                    make(PredictionKind.DEADLINE_OVERLAP, listOf(duty, opportunity), minOf(duty.due, opportunity.due),
                        minOf(duty.relevance, opportunity.relevance), Confidence.HYPOTHESIS, today)
                }
        }
    }

    private fun make(kind: PredictionKind, signals: List<Signal>, due: LocalDate, relevance: Int,
                     confidence: Confidence, today: LocalDate): Prediction {
        val evidence = signals.flatMap { it.evidence }.distinctBy { Triple(it.ref, it.quote, it.kind) }
        val key = ArrayList<String>()
        key += kind.name
        signals.sortedBy { it.id }.forEach { signal ->
            key += listOf(signal.id, signal.kind.name, signal.title, signal.due.toString())
            signal.evidence.sortedWith(compareBy<SignalEvidence> { it.ref }.thenBy { it.quote }).forEach {
                key += listOf(it.ref, it.quote, it.kind.name)
            }
        }
        return Prediction(digest(key), kind, signals.map { it.title }, due, relevance, confidence,
            urgency(due, today), evidence)
    }

    private fun urgency(due: LocalDate, today: LocalDate): Urgency = when {
        due.isBefore(today) -> Urgency.OVERDUE
        !due.isAfter(today.plusDays(2)) -> Urgency.IMMINENT
        !due.isAfter(today.plusDays(7)) -> Urgency.SOON
        else -> Urgency.LATER
    }

    private fun safeWeight(value: Double) = if (value.isFinite()) value.coerceIn(-1.0, 1.0) else 0.0

    private fun contextKey(item: Prediction) = "predictive:" + item.kind.name
    private fun usefulKey(item: Prediction) = "predictive-useful:" + item.id
    private fun dismissKey(item: Prediction) = "predictive-dismiss:" + item.id

    private fun checkActive(active: () -> Boolean) {
        if (!active()) throw CancellationException("Predictive review revoked")
    }

    companion object {
        private const val HORIZON = 30L
        private const val MAX_VISIBLE = 20
        private const val MAX_OVERDUE = 5
        private const val MAX_ADJUSTMENT = 10.0
        private const val EXACT_WEIGHT = 0.7
        private const val OVERLAP_DAYS = 1L

        // Letters only, so the memory secret filter never mistakes a digest for an account number.
        internal fun digest(parts: List<String>): String {
            val hash = MessageDigest.getInstance("SHA-256")
            for (part in parts) {
                val bytes = part.toByteArray(Charsets.UTF_8)
                hash.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array())
                hash.update(bytes)
            }
            val alphabet = "abcdefghijklmnop"
            return hash.digest().joinToString("") {
                val n = it.toInt() and 255
                "${alphabet[n shr 4]}${alphabet[n and 15]}"
            }
        }
    }
}
