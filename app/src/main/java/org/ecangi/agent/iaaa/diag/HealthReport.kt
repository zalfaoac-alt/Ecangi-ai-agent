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

    fun overall(incidents: List<Incident>, lastCheck: Long?, now: Long, exitCoverage: Boolean): Overall {
        val open = incidents.filter { it.open }
        return when {
            open.any { it.severity == Incident.Severity.P0 } -> Overall.CRITICAL
            open.any { it.severity <= Incident.Severity.P2 } -> Overall.ATTENTION
            lastCheck == null || now - lastCheck > STALE_MS || !exitCoverage -> Overall.UNKNOWN
            else -> Overall.HEALTHY
        }
    }

    fun label(o: Overall) = when (o) {
        Overall.HEALTHY -> "سليم (آخر فحص حديث، ولا حوادث مفتوحة مهمة)"; Overall.ATTENTION -> "يحتاج انتباهاً"
        Overall.CRITICAL -> "حادثة حرجة مفتوحة"; Overall.UNKNOWN -> "غير معروف: الفحص قديم أو التغطية ناقصة"
    }

    fun coverage(exitCoverage: Boolean) = listOf(
        "Covered: crashes in this app's code, Android's record of why the process ended" + (if (exitCoverage) "" else " (unavailable below Android 11)") +
            ", task/goal/approval consistency, repeated tool or provider failures, the daily check itself.",
        "Not covered: crashes before the app starts, a Force Stop (nothing runs after it), problems inside other apps, " +
            "wrong answers that look consistent. Eagle cannot detect every error.")

    fun markdown(incidents: List<Incident>, overall: Overall, build: String, lastCheck: Long?, exitCoverage: Boolean,
                 resources: String = ""): String = buildString {
        appendLine("# Eagle health report"); appendLine("Build: `$build` · overall: **$overall** · last check: ${lastCheck ?: "never"}")
        coverage(exitCoverage).forEach { appendLine("- $it") }
        if (resources.isNotBlank()) { appendLine(); appendLine("## Resources (last daily check)"); resources.lines().forEach { appendLine("- $it") } }
        val open = incidents.filter { it.open }.sortedWith(compareBy<Incident> { it.severity }.thenByDescending { it.lastSeen })
        appendLine(); appendLine("## Open incidents (${open.size})")
        open.forEach { i ->
            appendLine("### ${i.severity} · ${i.title}")
            appendLine("- component: ${i.component} · rule: ${i.rule} · status: ${i.status} · cause: ${i.cause} · seen ${i.count}× · builds: ${i.builds.joinToString()}")
            if (i.expected.isNotBlank()) appendLine("- expected: ${i.expected}")
            if (i.observed.isNotBlank()) appendLine("- observed: ${i.observed}")
            i.evidence.forEach { appendLine("  - `${Sanitize.text(it, 200)}`") }
            appendLine("- look first at: ${Incident.FILES[i.component] ?: "unknown component"}")
        }
        val closed = incidents.count { !it.open }
        if (closed > 0) { appendLine(); appendLine("Resolved and verified: $closed") }
    }.trim().lines().joinToString("\n") { line -> if (line.isBlank()) line else line.takeWhile { it == ' ' } + Sanitize.text(line, 2_000) }

    fun json(incidents: List<Incident>, overall: Overall, build: String, lastCheck: Long?): String = JSONObject()
        .put("build", build).put("overall", overall.name).put("lastCheck", lastCheck)
        .put("incidents", JSONArray().apply { incidents.forEach { i -> put(JSONObject().put("fingerprint", i.fingerprint)
            .put("severity", i.severity.name).put("component", i.component).put("rule", i.rule).put("title", Sanitize.text(i.title))
            .put("status", i.status.name).put("cause", i.cause.name).put("count", i.count).put("firstSeen", i.firstSeen)
            .put("lastSeen", i.lastSeen).put("builds", JSONArray(i.builds)).put("expected", Sanitize.text(i.expected))
            .put("observed", Sanitize.text(i.observed)).put("evidence", JSONArray(i.evidence.map { Sanitize.text(it, 200) }))) } }).toString(2)
}
