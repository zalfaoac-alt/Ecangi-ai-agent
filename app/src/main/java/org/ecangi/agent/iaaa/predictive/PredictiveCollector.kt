package org.ecangi.agent.iaaa.predictive

import kotlinx.coroutines.CancellationException
import org.ecangi.agent.iaaa.creative.FeedbackStore
import org.ecangi.agent.iaaa.creative.InsightModule
import org.ecangi.agent.iaaa.radar.RadarModule
import java.time.Instant
import java.time.ZoneId

internal enum class PredictiveLimit {
    PROMISES_UNAVAILABLE, RADAR_UNAVAILABLE, RADAR_PARTIAL, INSIGHT_UNAVAILABLE, MEMORY_UNAVAILABLE
}

/** The saved evidence of one read, comparable with a later read. */
internal data class SourceSnapshot(val signals: List<Signal>, val limits: Set<PredictiveLimit>)

internal data class PredictiveResult(val lease: PredictiveLease, val asOf: Instant, val batch: PredictionBatch,
                                     val limits: Set<PredictiveLimit>, val evidence: SourceSnapshot? = null,
                                     val answers: Int = 0) {
    val cards: List<Prediction> get() = batch.cards
}

/** Existing local stores only. Null means that source or the memory cannot be read now; it is never an empty result. */
internal interface PredictiveEvidence {
    fun promises(now: Instant): List<Signal>?
    fun radar(now: Instant, zone: ZoneId): RadarRead?
    /** Changes whenever a source saved something new. Only counters: it is compared inside the publication fence. */
    fun revision(): List<Long>
    /** True while the commitment engine reminds him of commitments itself: they are then not announced twice. */
    fun commitmentsFollowed(): Boolean = false
    /** Runs [block] with one coherent snapshot of the owner's feedback. */
    suspend fun review(block: suspend (FeedbackStore) -> PredictionBatch): PredictionBatch?
    /** Runs a wholly local feedback write; false when the memory is not available for it. */
    fun record(block: suspend (FeedbackStore) -> Unit): Boolean
}

/** One read of the consented evidence, ranked locally and checked again before it is returned. */
internal class PredictiveCollector(private val evidence: PredictiveEvidence,
                                   private val clock: () -> Instant = Instant::now) {
    suspend fun collect(lease: PredictiveLease, active: () -> Boolean): PredictiveResult {
        val now = clock()
        if (lease.generations[InsightModule.ID] == null) {
            return PredictiveResult(lease, now, PredictionBatch(), setOf(PredictiveLimit.INSIGHT_UNAVAILABLE))
        }
        val snapshot = sourceSnapshot(lease, now, active)
        val batch = try {
            evidence.review { feedback ->
                PredictiveEngine(feedback).review(snapshot.signals, now.atZone(ZONE).toLocalDate(), now, active)
            }
        } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { null }
        // Re-read the selected saved evidence after ranking. A changed source, completion or profile
        // is not published as if it were the earlier snapshot. This does not query providers.
        PredictiveScanPolicy.verifyEvidence(active) { sourceSnapshot(lease, now, active) == snapshot }
        return if (batch != null) PredictiveResult(lease, now, batch, snapshot.limits, snapshot)
            else PredictiveResult(lease, now, PredictionBatch(), snapshot.limits + PredictiveLimit.MEMORY_UNAVAILABLE)
    }

    /** Reads the sources again with the present time: a completed, changed or expired item ends the earlier result. */
    fun stillHolds(result: PredictiveResult, active: () -> Boolean): Boolean {
        val now = clock()
        return result.asOf.atZone(ZONE).toLocalDate() == now.atZone(ZONE).toLocalDate() &&
            result.evidence == sourceSnapshot(result.lease, now, active)
    }

    private fun sourceSnapshot(lease: PredictiveLease, now: Instant, active: () -> Boolean): SourceSnapshot {
        val limits = mutableSetOf<PredictiveLimit>()
        val signals = mutableListOf<Signal>()
        if (lease.consent.promises && active()) {
            val rows = readable(lease, PROMISES_SOURCE) { evidence.promises(now) }
            if (rows == null) limits += PredictiveLimit.PROMISES_UNAVAILABLE else signals += rows
        }
        if (lease.consent.radar && active()) {
            val read = readable(lease, RadarModule.ID) { evidence.radar(now, ZONE) }
            if (read == null) limits += PredictiveLimit.RADAR_UNAVAILABLE else signals += read.signals
            if (read?.partial == true) limits += PredictiveLimit.RADAR_PARTIAL
        }
        PredictiveScanPolicy.requireActive(active)
        return SourceSnapshot(signals.sortedBy { it.id }, limits)
    }

    private fun <T> readable(lease: PredictiveLease, module: String, read: () -> T?): T? =
        if (lease.generations[module] == null) null else try { read() }
        catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { null }

    private companion object { val ZONE: ZoneId = ZoneId.of("Asia/Beirut") }
}
