package org.ecangi.agent.iaaa.predictive

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** Turns eligible signals into review cards. Pure: a card states what is saved, never an outcome. */
internal object PredictiveCards {
    private const val OVERLAP_DAYS = 1L
    private const val IMMINENT_DAYS = 2L
    private const val SOON_DAYS = 7L

    fun from(signal: Signal, today: LocalDate): Prediction {
        val kind = when (signal.kind) {
            SignalKind.OPPORTUNITY -> PredictionKind.OPPORTUNITY_REVIEW
            SignalKind.COUNTERPARTY_COMMITMENT -> PredictionKind.FOLLOW_UP
            SignalKind.OWNER_COMMITMENT -> if (signal.due.isBefore(today)) PredictionKind.OVERDUE_REVIEW
                else PredictionKind.UPCOMING_REVIEW
        }
        val confidence = if (signal.evidence.any { it.kind == EvidenceKind.VERIFIED_SOURCE })
            Confidence.SOURCE_BACKED else Confidence.RECORDED_ONLY
        return make(kind, listOf(signal), confidence, today)
    }

    /** Close dates establish a potential planning conflict, not actual causal dependence or failure. */
    fun overlaps(signals: List<Signal>, today: LocalDate, checkActive: () -> Unit): List<Prediction> {
        val obligations = signals.filter { it.kind == SignalKind.OWNER_COMMITMENT && !it.due.isBefore(today) }
        val bestByDate = signals.filter { it.kind == SignalKind.OPPORTUNITY }.groupBy { it.due }
            .mapValues { (_, sameDate) -> sameDate.sortedWith(BEST_FIRST).first() }
        return obligations.mapNotNull { duty ->
            checkActive()
            // A bounded date lookup preserves the same closest-day/relevance/id tie-break without a cross-product.
            (-OVERLAP_DAYS..OVERLAP_DAYS).mapNotNull { bestByDate[duty.due.plusDays(it)] }
                .minWithOrNull(compareBy<Signal> { abs(ChronoUnit.DAYS.between(duty.due, it.due)) }.then(BEST_FIRST))
                ?.let { make(PredictionKind.DEADLINE_OVERLAP, listOf(duty, it), Confidence.HYPOTHESIS, today) }
        }
    }

    /** A card over several signals takes the earliest date and the lowest relevance among them. */
    private fun make(kind: PredictionKind, signals: List<Signal>, confidence: Confidence,
                     today: LocalDate): Prediction {
        val evidence = signals.flatMap { it.evidence }.distinctBy { Triple(it.ref, it.quote, it.kind) }
        val key = ArrayList<String>()
        key += kind.name
        signals.sortedBy { it.id }.forEach { signal ->
            key += listOf(signal.id, signal.kind.name, signal.title, signal.due.toString())
            signal.evidence.sortedWith(compareBy<SignalEvidence> { it.ref }.thenBy { it.quote }).forEach {
                key += listOf(it.ref, it.quote, it.kind.name)
            }
        }
        val due = signals.minOf { it.due }
        return Prediction(PredictiveEngine.digest(key), kind, signals.map { it.title }, due,
            signals.minOf { it.relevance }, confidence, urgency(due, today), evidence)
    }

    private fun urgency(due: LocalDate, today: LocalDate): Urgency = when {
        due.isBefore(today) -> Urgency.OVERDUE
        !due.isAfter(today.plusDays(IMMINENT_DAYS)) -> Urgency.IMMINENT
        !due.isAfter(today.plusDays(SOON_DAYS)) -> Urgency.SOON
        else -> Urgency.LATER
    }

    private val BEST_FIRST = compareByDescending<Signal> { it.relevance }.thenBy { it.id }
}
