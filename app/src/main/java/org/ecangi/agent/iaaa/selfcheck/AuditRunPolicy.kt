package org.ecangi.agent.iaaa.selfcheck

internal object AuditRunPolicy {
    enum class Mode { LOCAL, FIXTURE, LIVE }
    enum class Transport { LOCAL, FAKE, LIVE }
    enum class Decision { ALLOWED, INSUFFICIENT_DATA, OWNER_START_REQUIRED, CEILING_REACHED }

    /** A named, versioned tariff and the complete planned count form part of the owner-reviewed estimate. */
    data class Estimate(val usdMicrosUpperBound: Map<String, Long>, val attempts: Int, val pricingVersion: String)

    fun transportAllowed(mode: Mode, transport: Transport, injectFault: Boolean): Boolean = when (mode) {
        Mode.LOCAL -> transport == Transport.LOCAL
        Mode.FIXTURE -> transport != Transport.LIVE
        Mode.LIVE -> !injectFault && transport != Transport.FAKE
    }

    fun liveStart(estimate: Estimate?, ownerApproved: Estimate?, usage: AuditSpendLedger.Snapshot): Decision {
        if (estimate == null || estimate.attempts <= 0 || estimate.pricingVersion.isBlank() ||
            !AuditSpendLedger.validBounds(estimate.usdMicrosUpperBound) || usage.unknownCost)
            return Decision.INSUFFICIENT_DATA
        if (estimate != ownerApproved) return Decision.OWNER_START_REQUIRED
        return if (AuditSpendLedger.fits(usage, estimate.usdMicrosUpperBound)) Decision.ALLOWED else Decision.CEILING_REACHED
    }
}
