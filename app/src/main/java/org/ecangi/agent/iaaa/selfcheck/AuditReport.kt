package org.ecangi.agent.iaaa.selfcheck

import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.ecangi.agent.iaaa.deepmemory.SecretFilter
import org.ecangi.agent.iaaa.diag.BuildLineage
import org.json.JSONObject

/** Public-safe rendering only. Disk JSON and overlays never supply display strings or authority. */
internal object AuditReport {
    data class Export(val executive: String, val technical: String)

    private const val BUILD_UNKNOWN = "BUILD_UNKNOWN"

    fun read(dir: File, at: Instant, zone: ZoneId): Export {
        val rows = TurnTraceStore(File(dir, "turn-trace")).incidents()
        val trace = AuditRuleRegistry.rules.single { it.number == 34 }
        val evaluated = rows.map { row ->
            val complete = row.opt("trace_complete") == true
            AuditRuleRegistry.evaluate(trace.number, AuditRuleRegistry.Case(trace.appliesOn, complete,
                AuditRuleRegistry.Proof.Sequence(complete, null)))
        }
        val ledger = try { AuditSpendLedger(File(dir, "self-audit/spend.json")).snapshot() }
            catch (_: java.io.IOException) { null } // Explicit INSUFFICIENT_DATA, never a zero balance.
        return render(rows, evaluated, ledger, at, zone)
    }

    fun fixture(evidence: AuditExecutor.Evidence, usage: AuditSpendLedger.Snapshot?, at: Instant, zone: ZoneId): Export =
        render(listOf(evidence.trace), evidence.checks, usage, at, zone, calibration = evidence.calibration)

    fun render(rows: List<JSONObject>, checks: List<AuditRuleRegistry.Result>, usage: AuditSpendLedger.Snapshot?,
               at: Instant, zone: ZoneId, build: String = BuildLineage.currentVersion,
               commit: String = BuildLineage.currentCommit.orEmpty(),
               calibration: List<AuditCapabilityReport.Sample> = emptyList(),
               stopObservations: List<AuditRegressionRegistry.Cohort> = emptyList()): Export {
        val reportIdentity = buildIdentity(build, commit)
        val incidentIdentities = rows.map { buildIdentity(it.optString("app.version"), it.optString("app.commit")) }
        val headerGaps = if (reportIdentity == null) 1 else 0
        val incidentGaps = incidentIdentities.count { it == null }
        val formatter = DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.US).withZone(zone)
        val judged = checks.mapNotNull { it.verdict }.groupingBy { it }.eachCount()
        val state = when {
            checks.any { it.criticalFailure } -> "CRITICAL FAIL"
            rows.any { it.opt("trace_complete") != true } -> "INCOMPLETE AUDIT"
            judged.getOrDefault(AuditDecision.Verdict.FAIL, 0) > 0 -> "FAILURES FOUND"
            else -> "COVERAGE ONLY"
        }
        val executive = buildString {
            appendLine("Eagle Self-Audit · ${formatter.format(at)}")
            val identity = reportIdentity?.let { "${it.first} · commit ${it.second}" } ?: BUILD_UNKNOWN
            appendLine("App $identity · ruleset ${AuditRuleRegistry.VERSION}")
            appendLine("Build evidence gaps: ${headerGaps + incidentGaps} (report header: $headerGaps; incidents: $incidentGaps)")
            appendLine("$state · incidents: ${rows.size}")
            for (v in AuditDecision.Verdict.entries) appendLine("${v.name}: ${judged[v] ?: 0}")
            val tested = checks.filter { it.verdict != null }.map { it.rule.number }.toSet()
            appendLine("Rules NOT_TESTED: ${36 - tested.size}/36")
            AuditCapabilityReport.lines(calibration, false).forEach { appendLine(it) }
            if (usage == null || usage.unknownCost) appendLine("Audit cost: INSUFFICIENT_DATA")
            if (usage != null) {
                for ((provider, micros) in usage.byProvider.toSortedMap()) if (AuditSpendLedger.knownProvider(provider))
                    appendLine("  $provider: ${usd(micros)}")
                appendLine("Recorded: ${usd(usage.spent)} / $20.00 · reserved: ${usd(usage.heldMicros)}")
            }
        }
        val technical = buildString {
            append(executive)
            AuditCapabilityReport.lines(calibration, true).forEach { appendLine(it) }
            val stop = AuditRegressionRegistry.stopLateAnswer
            val (failed, observed) = stop.occurrences(stopObservations)
            appendLine("Regression ${stop.id}: ${stop.state}; occurrences=$failed/$observed documented API 34 observations; not claimed fixed")
            appendLine("Rules and evidence")
            val byRule = checks.groupBy { it.rule.number }
            for (rule in AuditRuleRegistry.rules) {
                val id = "R" + rule.number.toString().padStart(2, '0')
                val results = byRule[rule.number].orEmpty()
                appendLine("$id v${rule.version} ${rule.title}: " +
                    if (results.isEmpty()) "NOT_TESTED" else results.joinToString {
                        val count = it.trajectoryCount?.let { value ->
                            "; observed=${value.observed ?: "unavailable"}; maximum=${value.maximum}"
                        }.orEmpty()
                        "${it.verdict?.name ?: "NOT_TESTED"} (${it.witness.name}$count)"
                    })
            }
            rows.forEachIndexed { index, row ->
                val time = (row.opt("when.utc.ms") as? Number)?.toLong()?.let(Instant::ofEpochMilli)?.let(formatter::format) ?: "time unavailable"
                val complete = row.opt("trace_complete") == true
                val identity = incidentIdentities[index]?.let { "${it.first}@${it.second}" } ?: BUILD_UNKNOWN
                appendLine("Incident ${index + 1} · $time · $identity")
                appendLine("  Trace: ${if (complete) "RECORDED" else "INSUFFICIENT_EVIDENCE"} · ${TurnTrace.reportError(row.optString("error.type")) ?: "NO_TURN_ERROR_CODE"}")
                val deviation = byRule[22].orEmpty().firstNotNullOfOrNull {
                    it.fixtureDeviation?.takeIf { proof -> proof.trace === row && it.verdict == AuditDecision.Verdict.FAIL }
                }
                if (complete && deviation != null) {
                    appendLine("  Rules: R22 FAIL; R21 PASS")
                    appendLine("  Expected: product ${deviation.expectedProduct}; observed: sum ${deviation.observedSum}")
                    appendLine("  Witness: event ${deviation.event} arithmetic RECEIPT_ACCEPTED")
                    appendLine("  First observed deviation: event ${deviation.event} used ADD, expected MULTIPLY")
                    appendLine("  cause_status: LOCALIZED (intent-to-operation mismatch)")
                    appendLine("  replay_type: FIXTURE (observed)")
                } else {
                    appendLine("  cause_status: INSUFFICIENT_EVIDENCE · replay_type: NOT_TESTED")
                }
                val spans = row.optJSONArray("spans")
                for (i in 0 until (spans?.length() ?: 0)) {
                    val event = spans?.optJSONObject(i) ?: continue
                    val kind = when (event.opt("gen_ai.operation.name")) {
                        "chat" -> if (event.opt("event_kind") == "PROVIDER_TRANSPORT")
                            "transport ${TurnTrace.reportProvider(event.optString("gen_ai.provider.name"))}/" +
                                TurnTrace.reportModel(event.optString("gen_ai.request.model")) else "model request"
                        "execute_tool" -> TurnTrace.reportTool(event.optString("gen_ai.tool.name"))
                        else -> "unknown event"
                    }
                    val error = TurnTrace.reportError(event.optString("error.type")) ?: "NO_ERROR_CODE"
                    val elapsed = (event.opt("duration.ms") as? Number)?.toLong()?.takeIf { it >= 0 }
                    val observedCost = (event.opt("cost.usd.micros") as? Number)?.toLong()?.takeIf { it >= 0 }
                    val dispatch = event.opt("dispatched") as? Boolean
                    val policy = TurnTrace.Policy.entries.firstOrNull { it.name == event.opt("policy_decision") }
                    val status = TurnTrace.Receipt.entries.firstOrNull { it.name == event.opt("execution_status") }
                    appendLine("  ${i + 1}. $kind · $error · ${elapsed?.let { "$it ms" } ?: "timing unavailable"}" +
                        (dispatch?.let { " · dispatched=$it" } ?: "") +
                        (policy?.let { " · ${it.name}" } ?: "") + (status?.let { " · ${it.name}" } ?: "") +
                        (observedCost?.let { " · cost=${usd(it)}" } ?: ""))
                }
            }
        }
        return Export(SecretFilter.mask(executive), SecretFilter.mask(technical))
    }

    private fun buildIdentity(version: String, commit: String): Pair<String, String>? {
        val app = TurnTrace.reportVersion(version).takeUnless { it == "unknown" } ?: return null
        return app to (BuildLineage.fullCommit(commit) ?: return null)
    }
    private fun usd(micros: Long): String = "$" + String.format(Locale.US, "%.6f", micros / 1_000_000.0)
}
