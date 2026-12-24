package org.ecangi.agent.iaaa.radar

import java.time.Instant
import java.util.concurrent.CancellationException

internal enum class ScanState { COMPLETE, DEGRADED, BUDGET_EXHAUSTED, STOPPED }
internal enum class SourceFailure { NOT_AUTHORIZED, ACCESS_FAILED, RECEIPT_MISMATCH }

internal sealed interface AcquisitionResult {
    data class Found(val notices: List<Pair<OpportunityNotice, SourceEvidence>>,
        val moreAvailable: Boolean = false,
        val nextOffset: Int? = null,
        val failure: SourceFailure? = null,
        val filteredRows: Int = 0) : AcquisitionResult
    data class Unavailable(val cause: SourceFailure) : AcquisitionResult
}

internal data class RadarScanRequest(
    val sourceIds: List<String>,
    val previous: List<OpportunityRecord>,
    val maxSources: Int,
    val now: Instant
)

internal data class RadarScan(
    val state: ScanState,
    val records: List<OpportunityRecord>,
    /** Local proposals only. No notification or outbound action has been dispatched. */
    val newAlerts: List<OpportunityRecord>,
    val unavailable: Map<String, SourceFailure>,
    val attemptedSources: Int,
    val sourcesWithMore: Set<String> = emptySet()
)

/**
 * Isolated scan core: requests only registered, permitted sources. The supplied acquisition callback
 * must be the existing read-only transport, not a model-selected arbitrary tool.
 * The active predicate must be bound to the caller's original cancellation generation.
 * The core never writes storage, sends mail, creates commitments, or schedules notifications.
 */
internal class OpportunityRadar(private val registry: OpportunitySourceRegistry) {
    fun scan(request: RadarScanRequest, active: () -> Boolean, acquire: (String) -> AcquisitionResult): RadarScan {
        require(request.maxSources >= 0)
        val progress = ScanProgress()
        return try {
            val exhausted = scanSources(request, active, acquire, progress)
            ensureActive(active)
            val records = OpportunityDeduper.merge(request.previous, progress.received)
            val alerts = newAlerts(records, request, progress.received)
            ensureActive(active)
            val state = when {
                exhausted -> ScanState.BUDGET_EXHAUSTED
                progress.unavailable.isNotEmpty() || progress.more.isNotEmpty() -> ScanState.DEGRADED
                else -> ScanState.COMPLETE
            }
            RadarScan(state, records, alerts, progress.unavailable.toMap(), progress.attempts, progress.more.toSet())
        } catch (_: CancellationException) {
            RadarScan(ScanState.STOPPED, request.previous.toList(), emptyList(),
                progress.unavailable.toMap(), progress.attempts)
        }
    }

    private fun scanSources(
        request: RadarScanRequest, active: () -> Boolean, acquire: (String) -> AcquisitionResult, progress: ScanProgress
    ): Boolean {
        for (id in request.sourceIds.distinct()) {
            ensureActive(active)
            when {
                !registry.canAcquire(id) -> progress.unavailable[id] = SourceFailure.NOT_AUTHORIZED
                progress.attempts >= request.maxSources -> return true
                else -> acquireSource(id, request.now, active, acquire, progress)
            }
        }
        return false
    }

    private fun acquireSource(
        id: String, now: Instant, active: () -> Boolean, acquire: (String) -> AcquisitionResult, progress: ScanProgress
    ) {
        ensureActive(active)
        progress.attempts++
        val result = try {
            acquire(id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            AcquisitionResult.Unavailable(SourceFailure.ACCESS_FAILED)
        }
        ensureActive(active)
        when (result) {
            is AcquisitionResult.Unavailable -> progress.unavailable[id] = result.cause
            is AcquisitionResult.Found -> {
                if (result.nextOffset != null || (result.moreAvailable && result.failure == null)) progress.more += id
                result.failure?.let { progress.unavailable[id] = it }
                acceptReceipts(id, result.notices, now, active, progress)
            }
        }
    }

    private fun acceptReceipts(
        id: String, notices: List<Pair<OpportunityNotice, SourceEvidence>>, now: Instant,
        active: () -> Boolean, progress: ScanProgress
    ) {
        for ((notice, receipt) in notices) {
            ensureActive(active)
            if (receipt.sourceId != id) progress.unavailable[id] = SourceFailure.RECEIPT_MISMATCH
            else progress.received += OpportunityRecord.assess(notice, receipt, registry, now).pending()
        }
    }

    private fun newAlerts(records: List<OpportunityRecord>, request: RadarScanRequest,
        received: List<OpportunityRecord>): List<OpportunityRecord> =
        records.filter { record ->
            !record.notified && record.decision == OwnerDecision.NONE &&
                record.verification == Verification.CONFIRMED &&
                (record.opening(request.now) == Opening.OPEN ||
                    record.notice.category == NoticeCategory.EMERGING_SIGNAL) &&
                received.any { it.verification == Verification.CONFIRMED &&
                    OpportunityDeduper.sameIdentity(it.notice, record.notice) }
        }

    private fun ensureActive(active: () -> Boolean) {
        if (!active()) throw CancellationException("Radar scan stopped")
    }

    private class ScanProgress {
        val received = mutableListOf<OpportunityRecord>()
        val unavailable = linkedMapOf<String, SourceFailure>()
        val more = linkedSetOf<String>()
        var attempts = 0
    }
}
