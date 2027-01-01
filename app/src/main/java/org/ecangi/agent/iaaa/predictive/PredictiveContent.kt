package org.ecangi.agent.iaaa.predictive

import org.ecangi.agent.R

internal enum class PredictiveLook { BODY, ERROR, TITLE, LABEL, SMALL }

/** One line of the review: a localized text with its value, or saved evidence shown exactly as stored. */
internal data class PredictiveLine(val text: Int?, val arg: Any? = null, val saved: String = "",
                                   val look: PredictiveLook = PredictiveLook.BODY, val tag: String? = null)

/** One consent choice; [choose] gives the whole selection after the owner ticks or clears it. */
internal data class PredictiveSource(val label: Int, val tag: String, val checked: Boolean, val enabled: Boolean,
                                     val choose: (Boolean) -> PredictiveSelection)

internal fun predictionLabel(kind: PredictionKind): Int = when (kind) {
    PredictionKind.OVERDUE_REVIEW -> R.string.predictive_overdue
    PredictionKind.UPCOMING_REVIEW -> R.string.predictive_due
    PredictionKind.FOLLOW_UP -> R.string.predictive_follow
    PredictionKind.OPPORTUNITY_REVIEW -> R.string.predictive_opportunity
    PredictionKind.DEADLINE_OVERLAP -> R.string.predictive_overlap
}

internal fun confidenceLabel(confidence: Confidence): Int = when (confidence) {
    Confidence.HYPOTHESIS -> R.string.predictive_hypothesis
    Confidence.RECORDED_ONLY -> R.string.predictive_recorded
    Confidence.SOURCE_BACKED -> R.string.predictive_source_backed
}

internal fun evidenceLabel(kind: EvidenceKind): Int = when (kind) {
    EvidenceKind.RECORDED -> R.string.predictive_recorded_evidence
    EvidenceKind.VERIFIED_SOURCE -> R.string.predictive_verified_evidence
    EvidenceKind.CONFIRMED_CONTEXT -> R.string.predictive_memory_evidence
}

internal fun limitLabel(limit: PredictiveLimit): Int = when (limit) {
    PredictiveLimit.PROMISES_UNAVAILABLE -> R.string.predictive_promises_unavailable
    PredictiveLimit.RADAR_UNAVAILABLE -> R.string.predictive_radar_unavailable
    PredictiveLimit.RADAR_PARTIAL -> R.string.predictive_radar_partial
    PredictiveLimit.INSIGHT_UNAVAILABLE -> R.string.predictive_insight_unavailable
    PredictiveLimit.MEMORY_UNAVAILABLE -> R.string.predictive_memory_unavailable
}

/** What the wording of the review is, separate from how it is drawn. */
internal object PredictiveContent {
    /** The daily check can be chosen only together with at least one source to check. */
    fun sources(chosen: PredictiveSelection, idle: Boolean): List<PredictiveSource> = listOf(
        PredictiveSource(R.string.predictive_promises, "predictive-promises", chosen.promises, idle) {
            chosen.copy(promises = it)
        },
        PredictiveSource(R.string.predictive_radar, "predictive-radar", chosen.radar, idle) {
            chosen.copy(radar = it)
        },
        PredictiveSource(R.string.predictive_daily, "predictive-daily", chosen.daily, idle && chosen.anySource) {
            chosen.copy(daily = it)
        })

    fun status(state: PredictiveReviewState): List<PredictiveLine> = buildList {
        if (state.busy) add(PredictiveLine(R.string.predictive_busy))
        if (state.failed) add(PredictiveLine(R.string.predictive_failed, look = PredictiveLook.ERROR))
        if (state.evidenceChanged) add(PredictiveLine(R.string.predictive_evidence_changed,
            look = PredictiveLook.ERROR, tag = "predictive-evidence-changed"))
    }

    /** Nothing is dropped silently: every limit and every item that is not shown individually is stated. */
    fun summary(shown: PredictiveResult): List<PredictiveLine> = buildList {
        val batch = shown.batch
        add(PredictiveLine(R.string.predictive_as_of, PredictiveScanPolicy.displayedTime(shown.asOf)))
        shown.limits.forEach { add(PredictiveLine(limitLabel(it), look = PredictiveLook.ERROR)) }
        if (batch.hiddenOverdue > 0) add(PredictiveLine(R.string.predictive_more_overdue,
            batch.hiddenOverdue, tag = "predictive-hidden-overdue"))
        if (batch.hiddenUpcoming > 0) add(PredictiveLine(R.string.predictive_more_upcoming,
            batch.hiddenUpcoming, tag = "predictive-hidden-upcoming"))
        if (batch.cards.isEmpty() && shown.limits.isEmpty()) add(PredictiveLine(R.string.predictive_empty))
    }

    fun card(item: Prediction): List<PredictiveLine> = buildList {
        add(PredictiveLine(predictionLabel(item.kind), look = PredictiveLook.TITLE))
        add(PredictiveLine(confidenceLabel(item.confidence)))
        item.titles.forEach { add(PredictiveLine(null, saved = it)) }
        add(PredictiveLine(R.string.predictive_date, item.due.toString()))
        add(PredictiveLine(R.string.predictive_rank, item.relevance))
    }

    fun evidence(item: Prediction): List<PredictiveLine> = item.evidence.flatMap {
        listOf(PredictiveLine(evidenceLabel(it.kind), look = PredictiveLook.LABEL),
            PredictiveLine(null, saved = it.quote),
            PredictiveLine(null, saved = it.ref, look = PredictiveLook.SMALL),
            PredictiveLine(null, saved = PredictiveScanPolicy.displayedTime(it.observedAt),
                look = PredictiveLook.SMALL))
    }
}
