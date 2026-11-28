package org.ecangi.agent.iaaa.diag

import android.content.Context
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.ArithmeticNativeTool
import org.json.JSONObject

/** Local audit only. Historical incidents are evidence of a recorded fault, not proof of current failure. */
object ComprehensiveAudit {
    fun isCommand(text: String): Boolean = text.trim().trimEnd('.', '!').trim().lowercase(java.util.Locale.ROOT) in setOf(
        "الفحص الذاتي الشامل", "ابدأ الفحص الذاتي الشامل", "افحص نفسك", "افحص نفسك بالكامل", "run comprehensive self-audit", "run self-audit", "lance un auto-audit complet")

    @Synchronized
    fun run(context: Context): AuditRunner.Report {
        val app = context.applicationContext
        val check = Diagnostics.check(app, daily = true)
        val incidents = runCatching { Diagnostics.store(app).all() }
        val report = evaluate(check.isSuccess, incidents.isSuccess) { components ->
            incidents.getOrNull()?.count { it.open && it.component in components }
        }
        org.ecangi.agent.iaaa.deepmemory.DeviceKey.init(app)
        val at = System.currentTimeMillis()
        val payload = JSONObject().put("build", Diagnostics.build).put("at", at).put("report", text(report)).toString()
        val sealed = org.ecangi.agent.iaaa.deepmemory.SecureJson.encode(payload)
        check(org.ecangi.agent.iaaa.deepmemory.MemoryCrypto.isSealed(sealed)) { "Audit encryption unavailable" }
        val saved = app.getSharedPreferences("eagle_diag", Context.MODE_PRIVATE).edit()
            .remove("comprehensiveReport").remove("comprehensiveAt").remove("comprehensiveBuild")
            .putString("comprehensiveSealed", android.util.Base64.encodeToString(sealed, android.util.Base64.NO_WRAP)).commit()
        check(saved) { "Audit report persistence failed" }
        return report
    }

    fun lastReport(context: Context): String? {
        val prefs = context.getSharedPreferences("eagle_diag", Context.MODE_PRIVATE)
        return runCatching {
            org.ecangi.agent.iaaa.deepmemory.DeviceKey.init(context)
            val bytes = android.util.Base64.decode(prefs.getString("comprehensiveSealed", null) ?: return null, android.util.Base64.NO_WRAP)
            if (!org.ecangi.agent.iaaa.deepmemory.MemoryCrypto.isSealed(bytes)) return null
            val payload = JSONObject(org.ecangi.agent.iaaa.deepmemory.SecureJson.decode(bytes))
            if (!isCurrent(payload.getString("build"), Diagnostics.build, payload.getLong("at"), System.currentTimeMillis())) return null
            payload.getString("report").takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    internal fun isCurrent(savedBuild: String?, build: String, at: Long, now: Long): Boolean =
        savedBuild == build && at > 0 && at <= now && now - at <= 26 * 3600000L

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
        return AuditRunner.run(probes + AuditRunner.Probe("calculations.arithmetic", AuditRunner.Domain.CALCULATIONS) {
            arithmeticEvidence { operation, a, b ->
                runBlocking { JSONObject(ArithmeticNativeTool().execute(JSONObject().put("operation", operation).put("a", a).put("b", b))).getDouble("result") }
            }
        } + AuditRunner.Probe("security.redaction", AuditRunner.Domain.SECURITY) {
            redactionEvidence { Sanitize.text(it) }
        })
    }

    internal fun redactionEvidence(mask: (String) -> String): AuditRunner.Evidence {
        val cases = listOf("password=syntheticPass123" to "syntheticPass123",
            "Bearer syntheticToken123" to "syntheticToken123",
            "https://demo:syntheticUrlPass@example.org/path" to "syntheticUrlPass",
            "sample@example.org" to "sample@example.org")
        if (cases.any { (input, secret) -> val output = mask(input); output.isBlank() || output.contains(secret) })
            return AuditRunner.Evidence(AuditRunner.Status.FAIL, "Synthetic redaction case failed")
        if (!mask("ordinary diagnostic message").contains("ordinary diagnostic message"))
            return AuditRunner.Evidence(AuditRunner.Status.FAIL, "Redaction destroyed ordinary evidence")
        return AuditRunner.Evidence(AuditRunner.Status.PASS, "Four synthetic secret cases masked; ordinary evidence preserved")
    }

    internal fun arithmeticEvidence(calculate: (String, Double, Double) -> Double): AuditRunner.Evidence {
        val cases = listOf(Triple("add", 2.5, 3.5) to 6.0, Triple("subtract", 3.0, 7.0) to -4.0,
            Triple("multiply", -3.0, 4.0) to -12.0, Triple("divide", 9.0, 4.0) to 2.25)
        for ((input, expected) in cases) {
            val actual = calculate(input.first, input.second, input.third)
            if (actual != expected) return AuditRunner.Evidence(AuditRunner.Status.FAIL, "Arithmetic synthetic case failed: " + input.first)
        }
        return AuditRunner.Evidence(AuditRunner.Status.PASS, "Four synthetic arithmetic operations matched expected results")
    }

    fun text(report: AuditRunner.Report): String = buildString {
        appendLine("Phase 5B — " + Diagnostics.build)
        appendLine("Coverage complete: " + report.complete)
        appendLine("Healthy: " + report.healthy)
        report.results.forEach { appendLine(it.domain.name + " | " + it.status.name + " | " + it.detail + " | " + it.durationMs + " ms") }
    }
}
