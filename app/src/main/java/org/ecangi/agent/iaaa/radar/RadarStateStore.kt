package org.ecangi.agent.iaaa.radar

import org.ecangi.agent.iaaa.deepmemory.EvidenceOrder
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong

internal enum class AlertDelivery { NONE, RESERVED, POSTED, UNKNOWN, BLOCKED }

internal data class RadarState(
    val generation: Long = 0,
    val config: RadarConfig? = null,
    val records: List<OpportunityRecord> = emptyList(),
    val lastScanAt: Instant? = null,
    val lastScanState: ScanState? = null,
    val scanSerial: Long = 0,
    val delivery: AlertDelivery = AlertDelivery.NONE,
    val alertCount: Int = 0,
    val unavailable: Map<String, SourceFailure> = emptyMap(),
    val sourcesWithMore: Set<String> = emptySet(),
    val reservedNotices: List<OpportunityNotice> = emptyList()
) {
    /** Saved notices and his decisions stay, but the scan of one country never counts as a scan of another. */
    fun withoutScan(): RadarState = copy(lastScanAt = null, lastScanState = null,
        unavailable = emptyMap(), sourcesWithMore = emptySet())
}

internal interface RadarPersistence {
    fun read(): RadarState
    fun write(next: RadarState)
}

/** All transitions persist before reporting success. A stop or config change invalidates in-flight scans. */
internal class RadarStateStore(private val persistence: RadarPersistence) {
    @Synchronized fun snapshot() = persistence.read()

    @Synchronized fun configure(config: RadarConfig): RadarState {
        require(ReliefWebAdapter.request(config) != null || !config.approved)
        require(config.approved || config.semanticConsent == null)
        val old = snapshot()
        val next = old.copy(generation = Math.incrementExact(old.generation), config = config,
            delivery = unresolved(old.delivery))
        return save(if (old.config?.sameSearch(config) != false) next else next.withoutScan())
    }

    @Synchronized fun disable(): RadarState {
        val old = snapshot()
        return save(old.copy(generation = Math.incrementExact(old.generation),
            config = old.config?.copy(recurring = false, notifications = false, approved = false, semanticConsent = null),
            delivery = unresolved(old.delivery)))
    }

    @Synchronized fun commit(generation: Long, scan: RadarScan, now: Instant, notify: Boolean): RadarState? {
        val old = snapshot()
        if (old.generation != generation || old.config?.approved != true || scan.state == ScanState.STOPPED) return null
        val alerts = scan.newAlerts.filter { alert -> old.records.none {
            OpportunityDeduper.sameIdentity(it.notice, alert.notice) && (it.notified || it.decision != OwnerDecision.NONE)
        } }
        val reserve = notify && old.config.notifications && alerts.isNotEmpty()
        val serial = Math.incrementExact(old.scanSerial)
        val records = OpportunityDeduper.merge(old.records, scan.records).map { record ->
            val previous = old.records.firstOrNull { OpportunityDeduper.sameIdentity(it.notice, record.notice) }
            record.saved(serial).copy(decision = previous?.decision ?: record.decision,
                notified = record.notified || previous?.notified == true ||
                    (reserve && alerts.any { OpportunityDeduper.sameIdentity(it.notice, record.notice) }))
        }
        return save(old.copy(records = records, lastScanAt = now, lastScanState = scan.state,
            scanSerial = serial,
            delivery = if (reserve) AlertDelivery.RESERVED else unresolved(old.delivery),
            alertCount = if (reserve) alerts.size else old.alertCount,
            unavailable = scan.unavailable, sourcesWithMore = scan.sourcesWithMore,
            reservedNotices = if (reserve) alerts.map { it.notice } else emptyList()))
    }

    @Synchronized fun finishDelivery(generation: Long, serial: Long, result: AlertDelivery): Boolean {
        require(result in setOf(AlertDelivery.POSTED, AlertDelivery.BLOCKED, AlertDelivery.UNKNOWN))
        val old = snapshot()
        if (old.generation != generation || old.scanSerial != serial ||
            old.delivery != AlertDelivery.RESERVED) return false
        val records = if (result == AlertDelivery.BLOCKED) old.records.map { record ->
            if (old.reservedNotices.any { OpportunityDeduper.sameIdentity(it, record.notice) })
                record.copy(notified = false) else record
        } else old.records
        save(old.copy(delivery = result, records = records, reservedNotices = emptyList()))
        return true
    }

    @Synchronized fun decide(notice: OpportunityNotice, decision: OwnerDecision): RadarState {
        val old = snapshot()
        require(old.records.count { OpportunityDeduper.sameIdentity(it.notice, notice) } == 1)
        return save(old.copy(records = old.records.map {
            if (OpportunityDeduper.sameIdentity(it.notice, notice)) it.copy(decision = decision) else it
        }))
    }

    @Synchronized fun importLead(generation: Long, record: OpportunityRecord): RadarState? {
        val old = snapshot()
        if (old.generation != generation) return null
        require(record.verification == Verification.UNVERIFIED && record.notice.origin == NoticeOrigin.LEAD &&
            record.lastVerified == null && record.evidence.none { it.verified })
        return save(old.copy(records = OpportunityDeduper.merge(old.records, listOf(record))))
    }

    private fun unresolved(delivery: AlertDelivery): AlertDelivery =
        if (delivery == AlertDelivery.RESERVED) AlertDelivery.UNKNOWN else delivery

    private fun save(next: RadarState): RadarState {
        EvidenceOrder.changing(revision) { persistence.write(next) }
        return next
    }

    companion object {
        /**
         * Changes with every saved radar state of this process. The app saves only while holding ScreenPolicy, so
         * a publication under that lock can compare this number instead of reading the encrypted state again.
         */
        val revision = AtomicLong()
    }
}
