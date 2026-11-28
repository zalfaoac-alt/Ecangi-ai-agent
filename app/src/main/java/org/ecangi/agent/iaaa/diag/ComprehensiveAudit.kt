package org.ecangi.agent.iaaa.diag

import android.content.Context

/** Local audit only. Historical incidents are evidence of a recorded fault, not proof of current failure. */
object ComprehensiveAudit {
    fun run(context: Context): AuditRunner.Report {
        val app = context.applicationContext
        val check = Diagnostics.check(app, daily = true)
        val incidents = runCatching { Diagnostics.store(app).all() }
        return evaluate(check.isSuccess, incidents.isSuccess) { components ->
            incidents.getOrNull()?.count { it.open && it.component in components }
        }
    }

    internal fun evaluate(checkSucceeded: Boolean, ledgerReadable: Boolean, countOpen: (Set<String>) -> Int?): AuditRunner.Report {
        val probes = listOf(
            AuditRunner.Probe("diagnostics.execution", AuditRunner.Domain.DIAGNOSTICS) {
                if (checkSucceeded) AuditRunner.Evidence(AuditRunner.Status.PASS, "Local diagnostic invocation completed")
                else AuditRunner.Evidence(AuditRunner.Status.FAIL, "Local diagnostic invocation failed")
            },
            AuditRunner.Probe("storage.incident-ledger", AuditRunner.Domain.STORAGE) {
                if (ledgerReadable) AuditRunner.Evidence(AuditRunner.Status.PASS, "Incident ledger read completed")
                else AuditRunner.Evidence(AuditRunner.Status.UNKNOWN, "Incident ledger could not be read")
            }
        ) + mapOf(
            AuditRunner.Domain.EXECUTION to setOf("execution", "verification"),
            AuditRunner.Domain.PLANNING to setOf("goals"),
            AuditRunner.Domain.APPROVAL to setOf("approvals"),
            AuditRunner.Domain.PROVIDERS to setOf("provider"),
            AuditRunner.Domain.RESOURCES to setOf("process", "storage")
        ).map { (domain, components) ->
            AuditRunner.Probe("history." + domain.name, domain) {
                val count = if (ledgerReadable) countOpen(components) else null
                AuditRunner.Evidence(AuditRunner.Status.UNKNOWN,
                    if (count == null) "Incident history unavailable"
                    else "Open recorded incidents: " + count + "; independent current capability test required")
            }
        }
        return AuditRunner.run(probes)
    }

    fun text(report: AuditRunner.Report): String = buildString {
        appendLine("Phase 5B — " + Diagnostics.build)
        appendLine("Coverage complete: " + report.complete)
        report.results.forEach { appendLine(it.domain.name + " | " + it.status.name + " | " + it.detail) }
    }
}
