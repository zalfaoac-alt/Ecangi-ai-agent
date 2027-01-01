package org.ecangi.agent.iaaa.diag

/** When the failures of a service are worth telling him about, and when its recovery is proven. */
internal object ServiceRules {
    const val RULE = "service-failing"
    private const val REFUSALS = 2
    private const val FAILURES = 3
    private const val LASTING_MS = 10 * 60_000L
    private const val MINUTE_MS = 60_000L

    /** A refused key does not heal by waiting; anything else must last before it is more than a passing moment. */
    fun failing(s: ServiceState): Boolean = when {
        s.fault == null -> false
        !s.fault.soon -> s.failures >= REFUSALS
        else -> s.failures >= FAILURES && s.failed - s.since >= LASTING_MS
    }

    fun incidents(all: List<ServiceState>): List<Incident> = all.filter(::failing).map { s ->
        val fault = requireNotNull(s.fault)
        val serious = s.service.kind.main && fault != Fault.LIMIT
        Incident(fingerprint(s.service), s.service.kind.component, RULE,
            if (serious) Incident.Severity.P2 else Incident.Severity.P3, "${s.service.label} does not work now",
            "its requests are answered", "${s.failures} failures in a row over ${(s.failed - s.since) / MINUTE_MS} min: ${fault.reason}",
            listOf("fault=${fault.name}", "last worked=" + if (s.worked > 0) Stamp.full(s.worked) else "never seen"),
            if (fault.soon) Incident.Cause.PROBABLE else Incident.Cause.CONFIRMED)
    }

    /** The incidents that ended: the service itself answered after its last failure. Silence proves nothing. */
    fun proven(all: List<ServiceState>): Set<String> = all.filter { it.failures == 0 && it.worked > 0 }
        .map { fingerprint(it.service) }.toSet()

    private fun fingerprint(service: Service) = Incident.fingerprint(service.kind.component, RULE, code = service.id)
}
