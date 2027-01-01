package org.ecangi.agent.iaaa.predictive

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.ecangi.agent.iaaa.diag.Stamp
import java.time.Instant
import java.time.ZoneId

internal class PredictiveEvidenceChanged : Exception("Predictive evidence changed during review")

internal data class PredictiveConsent(val token: String = "", val promises: Boolean = false,
                                      val radar: Boolean = false, val daily: Boolean = false)
internal object PredictiveScanPolicy {
    const val MAX_REMEMBERED = 1_000

    fun admitted(consent: PredictiveConsent, token: String, background: Boolean,
                 moduleActive: Boolean, blocked: Boolean) =
        moduleActive && !blocked && token.isNotBlank() && token == consent.token &&
            (consent.promises || consent.radar) && (!background || consent.daily)
    fun newAlerts(cards: List<Prediction>, previous: Set<String>): Set<String> =
        cards.filter { it.urgency in setOf(Urgency.OVERDUE, Urgency.IMMINENT) }
            .mapTo(linkedSetOf()) { it.id }.minus(previous)
    fun newAlerts(eligibleIds: Set<String>, previous: Set<String>): Set<String> = eligibleIds - previous

    /**
     * IDs to remember after an alert. An eligible ID is never evicted. An earlier ID stays remembered while there is
     * room, because absence from one read does not prove that the item ended: it must not alert again when it returns.
     */
    fun alertLedger(eligibleIds: Set<String>, previous: Set<String>): Set<String> =
        eligibleIds + (previous - eligibleIds).take((MAX_REMEMBERED - eligibleIds.size).coerceAtLeast(0))

    fun requireActive(active: () -> Boolean) {
        if (!active()) throw CancellationException("Predictive consent revoked")
    }

    /** Changed evidence is a typed failure, not owner cancellation. Stop/revocation always wins. */
    fun verifyEvidence(active: () -> Boolean, unchanged: () -> Boolean) {
        requireActive(active)
        val same = unchanged()
        requireActive(active)
        if (!same) throw PredictiveEvidenceChanged()
    }

    suspend fun <T> retryEvidenceOnce(read: suspend () -> T): T = try {
        read()
    } catch (_: PredictiveEvidenceChanged) {
        currentCoroutineContext().ensureActive()
        read()
    }

    // At most two WorkManager retry requests per period, each scan itself re-reads once.
    fun retryWorkerAfterChange(attempt: Int): Boolean = attempt in 0..1

    fun displayedTime(at: Instant): String = Stamp.full(at.toEpochMilli(), ZoneId.of("Asia/Beirut"))
}
