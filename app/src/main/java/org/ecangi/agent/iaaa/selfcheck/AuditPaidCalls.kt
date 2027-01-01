package org.ecangi.agent.iaaa.selfcheck

import okhttp3.OkHttpClient
import org.ecangi.agent.iaaa.spend.SpendInterceptor
import org.ecangi.agent.iaaa.spend.SpendMeter

/** Pays only from a persisted, separately reviewed reservation; the ordinary account meter still applies. */
internal class AuditPaidCalls private constructor(
    private val ledger: AuditSpendLedger,
    private val ticket: AuditSpendLedger.Ticket,
    plan: List<Allowance>
) {
    data class Allowance(val provider: String, val upperBoundMicros: Long)
    private val unspent = plan.toMutableList()
    private val actual = plan.map { it.provider }.distinct().associateWith { 0L }.toMutableMap()
    private val unfinished = mutableSetOf<AllowanceUse>()
    private val uncertain = mutableSetOf<String>()
    private var closed = false

    class AllowanceUse internal constructor(internal val allowance: Allowance)

    @Synchronized fun beforeDispatch(provider: String): AllowanceUse {
        if (closed || uncertain.isNotEmpty() || snapshot(ledger, provider).unknownCost) reject(provider, "Audit provider cost is unsettled.")
        val next = unspent.indexOfFirst { it.provider == provider }
        if (next == -1) reject(provider, "No paid call remains in the approved audit plan.")
        return AllowanceUse(unspent.removeAt(next)).also(unfinished::add)
    }

    @Synchronized fun afterDispatch(use: AllowanceUse, measuredMicros: Long?) {
        if (!unfinished.remove(use)) return
        val provider = use.allowance.provider
        if (measuredMicros == null || measuredMicros < 0) {
            uncertain += provider
            ledger.flagUnknown(ticket)
            return
        }
        actual[provider] = Math.addExact(actual.getValue(provider), measuredMicros)
        if (measuredMicros > use.allowance.upperBoundMicros) {
            uncertain += provider
            ledger.flagUnknown(ticket)
        }
    }

    @Synchronized fun finish() {
        if (closed) return
        closed = true
        unfinished.forEach { uncertain += it.allowance.provider }
        if (!ledger.settle(ticket, actual, uncertain)) reject("audit", "Audit reservation could not be settled.")
    }

    companion object {
        fun open(ledger: AuditSpendLedger, plan: List<Allowance>, estimate: AuditRunPolicy.Estimate?,
                 approved: AuditRunPolicy.Estimate?): AuditPaidCalls {
            val fixedPlan = plan.toList()
            if (fixedPlan.isEmpty() || fixedPlan.any { !AuditSpendLedger.knownProvider(it.provider) || it.upperBoundMicros < 0 })
                reject("audit", "Audit cost estimate is incomplete.")
            val bounds = try {
                fixedPlan.groupBy { it.provider }
                    .mapValues { (_, calls) -> calls.fold(0L) { total, call -> Math.addExact(total, call.upperBoundMicros) } }
            } catch (_: ArithmeticException) { reject("audit", "Audit cost estimate exceeds the ceiling.") }
            if (estimate?.attempts != fixedPlan.size || estimate.usdMicrosUpperBound != bounds)
                reject("audit", "Audit plan no longer matches its estimate.")
            val reviewed = approved?.copy(usdMicrosUpperBound = approved.usdMicrosUpperBound.toMap())
            if (AuditRunPolicy.liveStart(estimate.copy(usdMicrosUpperBound = bounds), reviewed, snapshot(ledger, "audit")) !=
                AuditRunPolicy.Decision.ALLOWED) reject("audit", "Audit spending is not authorized or its cost cannot be verified.")
            val ticket = try { ledger.reserve(bounds) }
                catch (_: java.io.IOException) { reject("audit", "Audit spending reservation is unavailable.") }
            if (ticket == null) reject("audit", "Audit spending reservation is unavailable.")
            return AuditPaidCalls(ledger, ticket, fixedPlan)
        }

        private fun snapshot(ledger: AuditSpendLedger, provider: String): AuditSpendLedger.Snapshot =
            try { ledger.snapshot() }
            catch (_: java.io.IOException) { reject(provider, "Audit spending ledger is unavailable.") }

        private fun reject(provider: String, reason: String): Nothing = throw SpendMeter.BudgetReached(provider, reason)
    }
}

internal fun deepSeekAuditPayment(audit: SelfCheckBoundary.Session?, client: OkHttpClient): AuditPaidCalls? {
    return audit?.let {
        if (client.interceptors.none { interceptor -> interceptor is SpendInterceptor })
            throw SpendMeter.BudgetReached(SpendMeter.DEEPSEEK, "Audit cost meter is unavailable.")
        it.paid ?: throw SpendMeter.BudgetReached(SpendMeter.DEEPSEEK, "Audit mode does not authorize live calls.")
    }
}
