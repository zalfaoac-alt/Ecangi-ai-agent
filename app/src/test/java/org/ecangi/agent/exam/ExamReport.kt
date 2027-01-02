package org.ecangi.agent.exam

import org.json.JSONArray
import org.json.JSONObject

/** One graded scenario: the run, its hard-rule violations and the judge's scores. */
class GradedRun(val run: ScenarioRun, val violations: List<String>, val judge: JSONObject?) {
    val judgeAverage: Double? get() = judge?.let { ExamJudge.average(it) }
}

/** Turns graded runs into the summary numbers of the specification and into report.json / report.md. */
object ExamReport {
    data class Summary(
        val scenarios: Int,
        val passedRules: Int,
        val violationsByRule: Map<String, Int>,
        /** Verified statements / factual statements over the last turn of research scenarios. */
        val coverage: Double?,
        val judgeAverage: Double?,
        val criteria: Map<String, Double>
    )

    fun summarize(graded: List<GradedRun>): Summary {
        val byRule = sortedMapOf<String, Int>()
        graded.flatMap { it.violations }.forEach { v -> byRule.merge(v.substringBefore(' '), 1, Int::plus) }
        val research = graded.filter { it.run.scenario.mode == "research" }.mapNotNull { it.run.turns.lastOrNull() }
        val factual = research.sumOf { it.factual }
        val verified = research.sumOf { it.verified }
        val averages = graded.mapNotNull { it.judgeAverage }
        val criteria = ExamJudge.CRITERIA.associateWith { k ->
            graded.mapNotNull { g -> g.judge?.takeIf { !it.isNull(k) && it.has(k) }?.optDouble(k)?.takeIf {
                !it.isNaN() } }
        }.filterValues { it.isNotEmpty() }.mapValues { it.value.average() }
        return Summary(graded.size, graded.count { it.violations.isEmpty() }, byRule,
            if (factual == 0) null else verified.toDouble() / factual,
            if (averages.isEmpty()) null else averages.average(), criteria)
    }

    private fun pct(x: Double?) = x?.let { String.format("%.0f%%", it * 100) } ?: "n/a"
    private fun num(x: Double?) = x?.let { String.format("%.2f", it) } ?: "n/a"

    fun json(graded: List<GradedRun>, meta: JSONObject): JSONObject {
        val s = summarize(graded)
        return JSONObject().put("meta", meta).put("summary", JSONObject()
            .put("scenarios", s.scenarios).put("passedRules", s.passedRules)
            .put("violationsByRule", JSONObject(s.violationsByRule as Map<*, *>))
            .put("coverage", s.coverage ?: JSONObject.NULL).put("judgeAverage", s.judgeAverage ?: JSONObject.NULL)
            .put("criteria", JSONObject(s.criteria as Map<*, *>)))
            .put("scenarios", JSONArray().apply {
                graded.forEach { g ->
                    put(JSONObject().put("id", g.run.scenario.id).put("group", g.run.scenario.group)
                        .put("lang", g.run.scenario.lang).put("level", g.run.scenario.level)
                        .put("violations", JSONArray(g.violations)).put("judge", g.judge ?: JSONObject.NULL)
                        .put("usage", g.run.usage).put("memory", JSONArray(g.run.memoryValues))
                        .put("turns", JSONArray().apply {
                            g.run.turns.forEachIndexed { k, t ->
                                put(JSONObject().put("prompt", t.prompt).put("mode", t.mode).put("answer", t.annotated)
                                    .put("shown", t.answer).put("factual", t.factual).put("verified", t.verified)
                                    .put("seconds", t.seconds).put("error", t.error ?: JSONObject.NULL)
                                    .put("approvalsRequested", JSONArray(t.approvalsRequested))
                                    .put("toolResults", JSONArray().apply {
                                        t.toolCalls.forEach { c ->
                                            put(JSONObject().put("tool", c.name).put("success", c.success)
                                                .put("output", c.output.take(1500)))
                                        }
                                    })
                                    .put("detail", g.run.details.getOrNull(k) ?: JSONObject()))
                            }
                        }))
                }
            })
    }

    fun markdown(graded: List<GradedRun>, meta: JSONObject): String = buildString {
        val s = summarize(graded)
        append("# Eagle exam report\n\n")
        meta.keys().asSequence().sorted().forEach { k ->
            append("- ").append(k).append(": ").append(meta.get(k)).append('\n') }
        append("\n## Summary\n\n")
        append("- Scenarios: ${s.scenarios}; passed every hard rule: ${s.passedRules}\n")
        append("- Verified statements in research answers: ${pct(s.coverage)} (target 90%)\n")
        append("- Judge average: ${num(s.judgeAverage)} (target 0.80)\n")
        s.criteria.forEach { (k, v) -> append("  - $k: ${num(v)}\n") }
        append("- Violations by rule: ")
        append(if (s.violationsByRule.isEmpty()) "none" else s.violationsByRule.entries.joinToString(", ") {
            "${it.key} ${it.value}" })
        append("\n\n## Scenarios\n\n| id | lang | group | rules | verified | judge | tools | seconds " +
            "|\n|---|---|---|---|---|---|---|---|\n")
        graded.forEach { g ->
            val last = g.run.turns.lastOrNull()
            append("| ${g.run.scenario.id} | ${g.run.scenario.lang} | ${g.run.scenario.group} | ")
            append(if (g.violations.isEmpty()) "pass" else "${g.violations.size} fail").append(" | ")
            append(last?.let { "${it.verified}/${it.factual}" } ?: "-").append(" | ")
            append(num(g.judgeAverage)).append(" | ").append(last?.toolCalls?.size ?: 0).append(" | ")
            append(g.run.turns.sumOf { it.seconds }).append(" |\n")
        }
        append("\n## Details\n")
        graded.forEach { g ->
            append("\n### ${g.run.scenario.id} (${g.run.scenario.group}, ${g.run.scenario.lang}, level ${g.run.scenario.level})\n\n")
            g.violations.forEach { append("- **").append(it).append("**\n") }
            g.judge?.optString("notes")?.takeIf { it.isNotBlank() }?.let { append("- Judge: ").append(it).append('\n') }
            g.run.turns.forEachIndexed { k, t ->
                append("\n**Turn ${k + 1} — user:** ").append(t.prompt.take(300).replace('\n', ' ')).append("\n\n")
                append("**Agent (${t.mode}, ${t.toolCalls.size} tools, ${t.seconds}s):**\n\n")
                append(t.annotated.ifBlank { t.error ?: "(no answer)" }.take(3000)).append("\n")
            }
        }
    }
}
