package org.ecangi.agent.iaaa.orchestra

import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONObject

/**
 * What one finished call says about the tool itself, read only from Eagle's own receipt fields. The owner's refusal,
 * his Stop, his budget and a mistake in the arguments say nothing about the tool, so they neither count against it nor
 * open a way around his decision.
 */
internal class ToolOutcome private constructor(
    val key: String,
    /** true = it answered, false = it failed, null = this call proves nothing about it. */
    val good: Boolean?,
    /** The call certainly changed nothing, so another tool may do the same step without doing it twice. */
    val mayReplace: Boolean
) {
    companion object {
        /** Not the tool's fault, but another tool can still do the step. */
        private val ELSEWHERE = setOf("AUTH", "NETWORK", "ACCOUNT_REQUIRED", "CONTRACT_CHANGED", "UNKNOWN_SERVER")
        private val FAULTY = setOf("PROVIDER", "NOT_FOUND", "RATE_LIMIT", "TOOLKIT_UNAVAILABLE", "UNKNOWN_TOOL",
            "TOOL_ERROR", "RATE_LIMITED", "REDIRECT", "EMPTY", "NO_REPLY", "MALFORMED", "UNSUPPORTED_VERSION",
            "TOO_LARGE", "NO_TOOLS", "TOO_MANY_TOOLS", "TOO_MANY_PAGES", "DUPLICATE_TOOL")
        private val FAULTY_FAMILIES = listOf("HTTP_", "SERVER_ERROR_")

        /** null = not a call of an outside tool. */
        fun of(call: NativeToolCall, record: ToolExecutionRecord): ToolOutcome? {
            val arguments = json(call.arguments)
            val key = when (call.name) {
                "composio_execute" -> arguments?.optString("tool_slug")?.let { ToolOption.COMPOSIO + it }
                "mcp_read", "mcp_act" -> arguments?.let {
                    ToolOption.MCP + it.optString("server") + "/" + it.optString("tool")
                }
                else -> null
            }
            return key?.let { judge(it, call.name, record) }
        }

        private fun judge(key: String, tool: String, record: ToolExecutionRecord): ToolOutcome {
            if (record.success) return ToolOutcome(key, true, false)
            val receipt = json(record.output)
            val code = receipt?.optJSONObject("error")?.optString("code") ?: receipt?.optString("error_code").orEmpty()
            val faulty = code in FAULTY || FAULTY_FAMILIES.any(code::startsWith)
            val replaceable = faulty || code in ELSEWHERE
            return ToolOutcome(key, if (faulty) false else null, replaceable && nothingHappened(tool, receipt))
        }

        private fun nothingHappened(tool: String, receipt: JSONObject?): Boolean = when (tool) {
            "mcp_read" -> true   // only tools proven read-only run through it
            "mcp_act" -> receipt?.optString("native_status") == "NOT_SENT_OR_REFUSED"
            else -> receipt?.optString("result_type") == "blocked"
        }

        private fun json(text: String): JSONObject? = runCatching { JSONObject(text) }.getOrNull()
    }
}
