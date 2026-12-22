package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.execution.StepVerifier
import org.json.JSONArray
import org.json.JSONObject

internal object GuardFixtures {
    fun rec(name: String, ok: Boolean, out: String, status: StepVerifier.Status? = null, reason: String = "fixture") =
        ToolExecutionRecord("r-$name", name, ok, out, actionVerdict = status?.let { StepVerifier.Verdict(it, reason) })

    /** Runs the guard in plain-text mode (no envelope) and returns the final text. */
    fun text(records: List<ToolExecutionRecord>, question: String, model: String = "model prose"): String =
        ExecutionOutcomeGuard.apply(AgentAnswer(model, records, 1), records, records, question, false).text

    /** Runs the guard in envelope mode with the given claimed tool ids and returns the visible answer. */
    fun envelope(records: List<ToolExecutionRecord>, question: String, claims: List<String>,
                 model: String = "model prose"): String {
        val raw = JSONObject().put("mode", "chat").put("answer", model).put("citations", JSONArray())
            .put("claimed_actions", JSONArray(claims)).toString()
        val out = ExecutionOutcomeGuard.apply(AgentAnswer(raw, records, 1), records, records, question, true)
        return JSONObject(out.text).getString("answer")
    }
}
