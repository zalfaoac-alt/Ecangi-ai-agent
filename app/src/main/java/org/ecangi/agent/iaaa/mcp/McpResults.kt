package org.ecangi.agent.iaaa.mcp

import org.json.JSONObject

/** The JSON of a call's result, written by Eagle from its own facts; what a server said travels only as data. */
internal object McpResults {
    private const val SERVER_NAME_CHARS = 40
    private const val TOOL_NAME_CHARS = 64

    fun denied(code: String, status: String? = null): String = JSONObject().put("success", false)
        .put("error_code", code).apply { status?.let { put("native_status", it) } }.toString()

    /** Adds which server and tool this result belongs to, so the owner's receipt can name them. */
    fun named(json: String, a: JSONObject): String = JSONObject(json)
        .put("server", a.optString("server").take(SERVER_NAME_CHARS))
        .put("tool", a.optString("tool").take(TOOL_NAME_CHARS)).toString()

    /** What Eagle itself knows about a call, never what the server or the model says. */
    fun nativeStatus(code: String) = when {
        code == "OK" -> "SENT_REPLY_RECEIVED_EFFECT_UNVERIFIED"
        code == "TOOL_ERROR" -> "SERVER_REPORTED_ERROR"
        code.startsWith("OUTCOME_UNKNOWN") -> "OUTCOME_UNKNOWN"
        else -> "NOT_SENT_OR_REFUSED"
    }

    /**
     * The result of a call that was sent, or refused before sending. A failure carries `effect_proof` only when Eagle
     * itself knows that nothing changed: the call never left, or it was a proven read.
     */
    fun render(outcome: McpHub.Outcome, a: JSONObject, mode: McpHub.Mode = McpHub.Mode.ACT): String {
        val proof = when {
            outcome.ok -> null
            mode == McpHub.Mode.READ -> EffectProof.READ_ONLY
            outcome.sent || nativeStatus(outcome.code) == "OUTCOME_UNKNOWN" -> null
            else -> EffectProof.NOT_DISPATCHED
        }
        val refused = !outcome.ok && outcome.code != "TOOL_ERROR"
        if (refused) return named(EffectProof.add(denied(outcome.code, status(outcome)), proof), a)
        val cut = McpTextCut.cut(outcome.text)
        return named(JSONObject().put("success", outcome.ok).put("native_status", nativeStatus(outcome.code))
            .put("untrusted_server_text", cut.text).put("truncated", outcome.truncated || cut.truncated)
            .put("full_length", maxOf(outcome.fullLength, outcome.text.length))
            .put("unsupported_content", outcome.unsupported)
            .put("effect_verified_by_eagle", false).put("effect_proof", proof)
            .apply { if (!outcome.ok) put("error_code", outcome.code) }.toString(), a)
    }

    private fun status(outcome: McpHub.Outcome): String = nativeStatus(outcome.code).let {
        if (outcome.sent && it == "NOT_SENT_OR_REFUSED") "SERVER_REPORTED_ERROR" else it
    }
}
