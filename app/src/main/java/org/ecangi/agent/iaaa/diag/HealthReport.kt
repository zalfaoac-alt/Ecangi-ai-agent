package org.ecangi.agent.iaaa.diag

import org.json.JSONArray
import org.json.JSONObject

/**
 * Phase 5A report: overall state, open incidents, evidence, cause class and coverage limits; exported only when he
 * taps Share (JSON for tools, Markdown for ChatGPT / Claude / Codex, naming the files to open first). Never "healthy"
 * when the checks are stale or coverage is partial.
 */
object HealthReport {
    enum class Overall { HEALTHY, ATTENTION, CRITICAL, UNKNOWN }
    const val STALE_MS = 26 * 3_600_000L

    /** Scope is recorded build identity, not proof of the build in which a historical fault originated. */
    enum class BuildScope(val key: String, val heading: String, val arabic: String) {
        CURRENT("current", "Current build", "حوادث مسجلة في الإصدار الحالي"),
        PRIOR("prior", "Prior builds", "سجل سابق"),
        UNKNOWN("unknown", "Unknown build", "إصدار غير محدد")
    }

    fun scopeOf(incident: Incident, build: String): BuildScope = when {
        // ApplicationExitInfo identifies the time and reason of a historical process death, not its APK build.
        // The stored builds remain intact as observation history; do not infer the originating build.
        incident.component == "process" && incident.rule.startsWith("exit-") -> BuildScope.UNKNOWN
        !knownBuild(build) -> BuildScope.UNKNOWN
        build in incident.builds -> BuildScope.CURRENT
        incident.builds.isNotEmpty() && incident.builds.all(::knownBuild) -> BuildScope.PRIOR
        else -> BuildScope.UNKNOWN
    }

    fun sortedOpen(incidents: List<Incident>): List<Incident> = incidents.filter { it.open }
        .sortedWith(compareBy<Incident> { it.severity }.thenByDescending { it.lastSeen })

    fun openGroups(incidents: List<Incident>, build: String): Map<BuildScope, List<Incident>> {
        val grouped = sortedOpen(incidents).groupBy { scopeOf(it, build) }
        return BuildScope.entries.associateWith { grouped[it].orEmpty() }
    }

    const val DORMANT_MS = 7 * 24 * 3_600_000L

    /**
     * Owner's decision (Dec 11 2026): an open incident not seen for 7 days (any build), or seen only on older
     * known builds, is dormant: listed in the history, not counted in the verdict. Dormant is never "resolved" - its
     * evidence stays and a recurrence on this build makes it active again. Unknown build identity proves nothing.
     */
    fun dormant(i: Incident, build: String?, now: Long): Boolean =
        i.open && build != null && knownBuild(build) &&
            (now - i.lastSeen > DORMANT_MS || (build !in i.builds && scopeOf(i, build) == BuildScope.PRIOR))

    fun overall(incidents: List<Incident>, lastCheck: Long?, now: Long, exitCoverage: Boolean, build: String? = null): Overall {
        val open = incidents.filter { it.open && !dormant(it, build, now) }
        return when {
            open.any { it.severity == Incident.Severity.P0 } -> Overall.CRITICAL
            open.any { it.severity <= Incident.Severity.P2 } -> Overall.ATTENTION
            // A check dated later than now (the phone's clock went back) proves nothing about now.
            lastCheck == null || now - lastCheck !in 0..STALE_MS || !exitCoverage -> Overall.UNKNOWN
            else -> Overall.HEALTHY
        }
    }

    fun label(o: Overall) = when (o) {
        Overall.HEALTHY -> "سليم (آخر فحص حديث، ولا حوادث مفتوحة مهمة)"; Overall.ATTENTION -> "يحتاج انتباهاً"
        Overall.CRITICAL -> "حادثة حرجة مفتوحة"; Overall.UNKNOWN -> "غير معروف: الفحص قديم أو التغطية ناقصة"
    }

    fun coverage(exitCoverage: Boolean) = listOf(
        "Covered: crashes in this app's code, Android's record of why the process ended" + (if (exitCoverage) "" else " (unavailable below Android 11)") +
            ", failed background work, task/goal/approval consistency, repeated tool or provider failures, the services Eagle uses, " +
            "the databases, free space, speed and screen stops, battery and network use, the daily check itself.",
        "Not covered: crashes before the app starts, a Force Stop (nothing runs after it), problems inside other apps, " +
            "wrong answers that look consistent. Eagle cannot detect every error.")

    fun markdown(incidents: List<Incident>, overall: Overall, build: String, lastCheck: Long?, exitCoverage: Boolean,
                 resources: String = ""): String = buildString {
        appendLine("# Eagle health report"); appendLine("Generated: ${Stamp.full(System.currentTimeMillis())}")
        appendLine("Build: `$build` · overall: **$overall** · last check: ${lastCheck?.let { Stamp.full(it) } ?: "never"}")
        coverage(exitCoverage).forEach { appendLine("- $it") }
        if (resources.isNotBlank()) { appendLine(); appendLine("## Resources (last daily check)"); resources.lines().forEach { appendLine("- $it") } }
        val now = System.currentTimeMillis()
        val sleeping = incidents.filter { dormant(it, build, now) }
        val groups = openGroups(incidents, build)
        appendLine(); appendLine("## Open incidents (${groups.values.sumOf { it.size }})")
        appendLine("Overall covers active open incidents. Groups reflect recorded build identity, not proven fault origin; " +
            "historical process exits are grouped as unknown origin because Android does not report the originating APK build.")
        if (sleeping.isNotEmpty()) appendLine("${sleeping.size} dormant (not seen on this build for 7 days, or only on older builds): " +
            "listed below, not counted in the overall verdict, never marked resolved.")
        groups.forEach { (scope, rows) ->
            appendLine(); appendLine("### ${scope.heading} (${rows.size})")
            rows.forEach { i ->
                appendLine("#### ${i.severity} · ${i.title}" + if (i in sleeping) " (dormant)" else "")
                appendLine("- component: ${i.component} · rule: ${i.rule} · status: ${i.status} · cause: ${i.cause} · seen ${i.count}× · builds: ${i.builds.joinToString()}")
                if (i.lastSeen > 0) appendLine("- first seen: ${Stamp.full(i.firstSeen)} · last seen: ${Stamp.full(i.lastSeen)}")
                if (i.expected.isNotBlank()) appendLine("- expected: ${i.expected}")
                if (i.observed.isNotBlank()) appendLine("- observed: ${i.observed}")
                i.evidence.forEach { appendLine("  - `${Sanitize.text(it, 200)}`") }
                if (i.returns > 0) appendLine("- REGRESSION: it came back ${i.returns}× after it had been proven gone")
                story(i)?.let { appendLine("- history: $it") }
                appendLine("- look first at: ${Incident.FILES[i.component] ?: "unknown component"}")
            }
        }
        val closed = incidents.filter { !it.open }.sortedByDescending { it.history.lastOrNull()?.at ?: it.lastSeen }
        if (closed.isNotEmpty()) {
            appendLine(); appendLine("## Resolved and verified: ${closed.size}")
            closed.take(CLOSED_SHOWN).forEach { appendLine("- ${it.title} · rule: ${it.rule} · seen ${it.count}×" + (story(it)?.let { s -> " · $s" } ?: "")) }
            if (closed.size > CLOSED_SHOWN) appendLine("- and ${closed.size - CLOSED_SHOWN} older ones")
        }
    }.trim().lines().joinToString("\n") { line -> if (line.isBlank()) line else line.takeWhile { it == ' ' } + Sanitize.text(line, 2_000) }

    private const val CLOSED_SHOWN = 30

    /** What became of an incident, oldest first; null for one recorded before histories were kept. */
    fun story(i: Incident): String? = i.history.takeIf { it.isNotEmpty() }
        ?.joinToString("; ") { "${it.status} ${Stamp.full(it.at)} on ${ToolFailureHistory.safeBuild(it.build)}" }

    fun json(incidents: List<Incident>, overall: Overall, build: String, lastCheck: Long?): String = JSONObject()
        .put("build", Sanitize.text(build, 60)).put("overall", overall.name).put("lastCheck", lastCheck)
        .put("overall_scope", "active_open_incidents_excluding_dormant")
        .put("build_scope_note", "Recorded build identity, not proven origin. Historical process exits are grouped as unknown origin; the observing builds are retained.")
        .put("open_counts", JSONObject().apply {
            openGroups(incidents, build).forEach { (scope, rows) -> put(scope.key, rows.size) }
        })
        .put("incidents", JSONArray().apply { incidents.forEach { i -> put(JSONObject().put("fingerprint", i.fingerprint.takeIf { Regex("[0-9a-f]{16}").matches(it) }
                ?: Sanitize.text(i.fingerprint, 64))
            .put("build_scope", scopeOf(i, build).key).put("dormant", dormant(i, build, System.currentTimeMillis()))
            .put("severity", i.severity.name).put("component", Sanitize.text(i.component, 40)).put("rule", Sanitize.text(i.rule, 60)).put("title", Sanitize.text(i.title))
            .put("status", i.status.name).put("cause", i.cause.name).put("count", i.count).put("firstSeen", i.firstSeen)
            .put("lastSeen", i.lastSeen).put("builds", JSONArray(i.builds.map { Sanitize.text(it, 60) })).put("expected", Sanitize.text(i.expected))
            .put("observed", Sanitize.text(i.observed)).put("evidence", JSONArray(i.evidence.map { Sanitize.text(it, 200) }))
            .put("came_back", i.returns).put("history", JSONArray(i.history.map { JSONObject().put("status", it.status.name)
                .put("at", it.at).put("build", ToolFailureHistory.safeBuild(it.build)) }))) } }).toString(2)
}

private fun knownBuild(build: String): Boolean =
    BuildLineage.shaOf(build).isNotBlank() && Incident.buildNumber(build) > 0
