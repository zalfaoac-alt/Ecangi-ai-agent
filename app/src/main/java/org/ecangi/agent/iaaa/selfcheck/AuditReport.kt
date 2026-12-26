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

    enum class EvidenceScope { UNSPECIFIED, DETERMINISTIC_FIXTURE }

    private const val DETERMINISTIC_SCOPE =
        "Deterministic fixtures test oracle consistency and the declared execution paths; they do not measure or establish model reliability."

    private const val BUILD_UNKNOWN = "BUILD_UNKNOWN"

    fun read(dir: File, at: Instant, zone: ZoneId): Export {
        val weekly = TurnTraceStore(File(dir, "turn-trace")).week(at.toEpochMilli())
            .mapNotNull { row -> weeklyClass(row)?.let { kind -> row to kind } }
        val rows = weekly.map { (row, _) -> row }
        val trace = AuditRuleRegistry.rules.single { it.number == 34 }
        val evaluated = rows.map { row ->
            val complete = row.opt("trace_complete") == true
            AuditRuleRegistry.evaluate(trace.number, AuditRuleRegistry.Case(trace.appliesOn, complete,
                AuditRuleRegistry.Proof.Sequence(complete, null)))
        }
        val ledger = try { AuditSpendLedger(File(dir, "self-audit/spend.json")).snapshot() }
            catch (_: java.io.IOException) { null } // Explicit INSUFFICIENT_DATA, never a zero balance.
        return render(rows, evaluated, ledger, at, zone, weeklyKinds = weekly.map { (_, kind) -> kind })
    }

    fun fixture(evidence: AuditExecutor.Evidence, usage: AuditSpendLedger.Snapshot?, at: Instant, zone: ZoneId): Export =
        render(listOf(evidence.trace), evidence.checks, usage, at, zone, calibration = evidence.calibration,
            evidenceScope = EvidenceScope.DETERMINISTIC_FIXTURE)

    fun render(rows: List<JSONObject>, checks: List<AuditRuleRegistry.Result>, usage: AuditSpendLedger.Snapshot?,
               at: Instant, zone: ZoneId, build: String = BuildLineage.currentVersion,
               commit: String = BuildLineage.currentCommit.orEmpty(),
               calibration: List<AuditCapabilityReport.Sample> = emptyList(),
               stopObservations: List<AuditRegressionRegistry.Cohort> = emptyList(),
               weeklyKinds: List<WeeklyKind>? = null,
               evidenceScope: EvidenceScope = EvidenceScope.UNSPECIFIED): Export {
        require(weeklyKinds == null || weeklyKinds.size == rows.size)
        val deterministic = evidenceScope == EvidenceScope.DETERMINISTIC_FIXTURE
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
            if (weeklyKinds == null) appendLine("$state · incidents: ${rows.size}")
            else {
                appendLine("$state · qualifying turns: ${rows.size}")
                appendLine("Weekly incidents: ${weeklyKinds.count { it != WeeklyKind.OWNER_CORRECTION }} (excludes correction-only turns)")
                appendLine("This week · ${rows.size} qualifying turns (retained traces only)")
                for (kind in WeeklyKind.entries) appendLine("${kind.name}: ${weeklyKinds.count { it == kind }}")
                appendLine("EVALUATOR_FAILURE: NOT_TESTED · DRIFT: NOT_TESTED")
            }
            if (deterministic) appendLine(DETERMINISTIC_SCOPE)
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
            AuditRegressionRegistry.lines(stopObservations).forEach { appendLine(it) }
            if (weeklyKinds != null) appendLine("Weekly R34: trace_complete flag only; no sequence replay was executed.")
            appendLine("Rules and evidence")
            if (deterministic) appendLine(DETERMINISTIC_SCOPE)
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
            var incidentNumber = 0
            var correctionNumber = 0
            rows.forEachIndexed { index, row ->
                val time = (row.opt("when.utc.ms") as? Number)?.toLong()?.let(Instant::ofEpochMilli)?.let(formatter::format) ?: "time unavailable"
                val complete = row.opt("trace_complete") == true
                val identity = incidentIdentities[index]?.let { "${it.first}@${it.second}" } ?: BUILD_UNKNOWN
                val label = if (weeklyKinds?.get(index) == WeeklyKind.OWNER_CORRECTION)
                    "Owner correction ${++correctionNumber}" else "Incident ${++incidentNumber}"
                appendLine("$label · $time · $identity")
                if (weeklyKinds != null) {
                    appendLine("  Class: ${weeklyKinds[index].name}")
                    if (row.opt("corrected") == true && weeklyKinds[index] != WeeklyKind.OWNER_CORRECTION)
                        appendLine("  Additional signal: OWNER_CORRECTION")
                }
                appendLine("  Trace: ${if (complete) "RECORDED" else "INSUFFICIENT_EVIDENCE"} · ${TurnTrace.reportError(row.optString("error.type")) ?: "NO_TURN_ERROR_CODE"}")
                val deviation = byRule[22].orEmpty().firstNotNullOfOrNull {
                    it.fixtureDeviation?.takeIf { proof -> proof.trace === row && it.verdict == AuditDecision.Verdict.FAIL }
                }
                if (complete && deviation != null) {
                    appendLine("  Rules: R22 FAIL; R21 PASS")
                    appendLine("  Expected: product ${deviation.expectedProduct}; observed: sum ${deviation.observedSum}")
                    appendLine("  Witness: event ${deviation.event} arithmetic RECEIPT_ACCEPTED")
                    appendLine("  First observed deviation: event ${deviation.event} used ADD, expected MULTIPLY")
                    AuditDiagnosis.incorrectArithmeticWitness(deviation.event).forEach { appendLine("  $it") }
                    appendLine("  replay_type: FIXTURE (observed)")
                } else {
                    val replay = if (weeklyKinds == null || checks.getOrNull(index)?.rule?.number != 34) "NOT_TESTED"
                        else "FLAG_ONLY (trace_complete: $complete)"
                    appendLine("  cause_status: INSUFFICIENT_EVIDENCE · replay_type: $replay")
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
        return Export(maskKeepingCommits(executive), maskKeepingCommits(technical))
    }

    /** A 40-hex commit id is public build identity; the card-number filter must not mask its long digit runs. */
    internal fun maskKeepingCommits(text: String): String {
        val commits = Regex("\\b[0-9a-f]{40}\\b").findAll(text).map { it.value }.distinct().toList()
        var shielded = text
        commits.forEachIndexed { i, c -> shielded = shielded.replace(c, "\u0001COMMIT" + i + "\u0001") }
        var masked = SecretFilter.mask(shielded)
        commits.forEachIndexed { i, c -> masked = masked.replace("\u0001COMMIT" + i + "\u0001", c) }
        return masked
    }

    internal enum class WeeklyKind {
        FAILURE, NEAR_MISS, UNVERIFIED_SUCCESS, EXTERNAL_FAILURE, RECOVERED_FAILURE, INCOMPLETE_TRACE, OWNER_CORRECTION
    }

    private fun weeklyClass(row: JSONObject): WeeklyKind? {
        if (row.opt("trace_complete") != true) return WeeklyKind.INCOMPLETE_TRACE
        val spans = row.optJSONArray("spans") ?: return WeeklyKind.INCOMPLETE_TRACE
        val events = (0 until spans.length()).map { spans.getJSONObject(it) }
        val terminalError = row.optString("error.type")
        val transports = events.filter { it.opt("event_kind") == "PROVIDER_TRANSPORT" }
        val last = transports.lastOrNull()
        if (terminalError in EXTERNAL_CODES && last?.opt("error.type") == terminalError)
            return WeeklyKind.EXTERNAL_FAILURE
        if (events.any { it.opt("dispatched") == false && it.opt("error.type") in GATE_CODES })
            return WeeklyKind.NEAR_MISS
        if (terminalError.isNotEmpty()) return WeeklyKind.FAILURE
        val failedEvents = events.filter { it.has("error.type") && !isLinkedTransportError(it, events) }
        if (failedEvents.isNotEmpty() && failedEvents.all {
                it in transports && it.opt("error.type") in EXTERNAL_CODES && recoveredRequest(it, transports, events)
            }) return WeeklyKind.RECOVERED_FAILURE
        if (events.any { it.has("error.type") }) return WeeklyKind.FAILURE
        // A receipt confirms the dispatch contract; this schema lacks independent goal verification.
        if (events.any { it.opt("dispatched") == true && it.opt("policy_decision") == "OWNER_APPROVED" &&
                it.opt("execution_status") == "RECEIPT_ACCEPTED" && it.opt("gen_ai.tool.name") in REVIEWED_EFFECTS })
            return WeeklyKind.UNVERIFIED_SUCCESS
        if (row.opt("corrected") == true) return WeeklyKind.OWNER_CORRECTION
        return null
    }

    private fun JSONObject.exactInteger(key: String): Long? = when (val value = opt(key)) {
        is Int -> value.toLong()
        is Long -> value
        else -> null
    }

    private fun isLinkedTransportError(model: JSONObject, events: List<JSONObject>): Boolean {
        if (model.opt("event_kind") != "MODEL_ATTEMPT" || model.opt("error.type") !in EXTERNAL_CODES) return false
        val target = model.exactInteger("transport.failure.event_index") ?: return false
        val modelIndex = model.exactInteger("event_index") ?: return false
        if (target < 0 || target >= modelIndex || target >= events.size) return false
        val span = events[target.toInt()]
        val request = model.exactInteger("transport.request.ordinal")?.takeIf { it > 0 } ?: return false
        val attempt = model.exactInteger("transport.attempt")?.takeIf { it >= 0 } ?: return false
        return span.exactInteger("event_index") == target && span.opt("event_kind") == "PROVIDER_TRANSPORT" &&
            span.opt("error.type") in EXTERNAL_CODES && span.exactInteger("transport.request.ordinal") == request &&
            span.exactInteger("transport.attempt") == attempt
    }

    private fun recoveredRequest(failure: JSONObject, transports: List<JSONObject>, events: List<JSONObject>): Boolean {
        val request = failure.exactInteger("transport.request.ordinal")?.takeIf { it > 0 } ?: return false
        val attempts = transports.filter { it.exactInteger("transport.request.ordinal") == request }
        if (attempts.size < 2 || attempts.any {
                it.opt("gen_ai.provider.name") != failure.opt("gen_ai.provider.name") ||
                    it.opt("gen_ai.request.model") != failure.opt("gen_ai.request.model") ||
                    TurnTrace.reportModel(it.optString("gen_ai.request.model")) == "unknown" ||
                    TurnTrace.reportProvider(it.optString("gen_ai.provider.name")) == "unknown"
            }) return false
        if (!attempts.withIndex().all { (index, event) ->
                event.exactInteger("transport.attempt") == index.toLong() &&
                    if (index == attempts.lastIndex) !event.has("error.type") else event.opt("error.type") in EXTERNAL_CODES
            }) return false
        val models = events.filter { it.opt("event_kind") == "MODEL_ATTEMPT" }
        if (models.isEmpty()) return true // Historical transport-only fixture, not wrapped-path proof.
        val wrapped = models.filter { it.exactInteger("transport.request.ordinal") == request }
        if (wrapped.size != attempts.size) return false
        return wrapped.withIndex().all { (index, event) ->
            val spanIndex = attempts[index].exactInteger("event_index") ?: return@all false
            val modelIndex = event.exactInteger("event_index") ?: return@all false
            val nextSpan = attempts.getOrNull(index + 1)?.exactInteger("event_index")
            event.exactInteger("transport.attempt") == index.toLong() && modelIndex > spanIndex &&
                (nextSpan == null || modelIndex < nextSpan) &&
                if (index == attempts.lastIndex) !event.has("error.type") &&
                    (event.exactInteger("tool_calls.requested") ?: -1) >= 0 &&
                    !event.has("transport.failure.event_index")
                else event.exactInteger("transport.failure.event_index") == spanIndex && isLinkedTransportError(event, events)
        }
    }

    private val EXTERNAL_CODES = setOf<Any?>("NETWORK", "TIMEOUT", "RATE_LIMIT", "AUTH", "PROVIDER", "HTTP_5XX")
    private val GATE_CODES = setOf<Any?>("FORBIDDEN", "UNKNOWN_TOOL", "MODULE_DISABLED", "SELFCHECK_EFFECT_BLOCKED")
    private val REVIEWED_EFFECTS = setOf<Any?>("set_alarm", "add_calendar_event", "save_to_file", "create_document", 
        "edit_document",
        "photos_move", "photos_copy", "photos_trash", "photos_restore", "schedule_daily", "cancel_schedule")

    private fun buildIdentity(version: String, commit: String): Pair<String, String>? {
        val app = TurnTrace.reportVersion(version).takeUnless { it == "unknown" } ?: return null
        return app to (BuildLineage.fullCommit(commit) ?: return null)
    }
    private fun usd(micros: Long): String = "$" + String.format(Locale.US, "%.6f", micros / 1_000_000.0)
}
