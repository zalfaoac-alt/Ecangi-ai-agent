package org.ecangi.agent.iaaa.orchestra

import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.composio.SignInEnded
import org.ecangi.agent.iaaa.mcp.EffectProof
import org.json.JSONObject

/**
 * What one finished call means for the tool and for the step it served, read only from Eagle's own receipt fields.
 * The owner's refusal, his Stop, his budget and a mistake in the arguments say nothing about the tool, so they do not
 * count against it; and every ending that is not known to be harmless closes the step.
 */
internal class ToolOutcome private constructor(
    val key: String,
    /** The contract the call was made for (remote servers); empty for app tools. */
    val contract: String,
    val verdict: Verdict,
    /** true = it answered, false = it failed, null = this call proves nothing about it. */
    val good: Boolean?
) {
    enum class Verdict {
        DONE,
        /** Eagle itself knows that nothing changed, and the reason is the tool: another tool may do the step. */
        REPLACEABLE,
        /** The same tool can be called again with better input: the step stays open, nothing is replaced. */
        CORRECTABLE,
        /** Refused, stopped, unknown, or anything not recognised: the step is over. */
        FINAL
    }

    companion object {
        /** Not the tool's fault, but another tool can still do the step. */
        private val ELSEWHERE = setOf("AUTH", "NETWORK", "SESSION_ENDED", "CONTRACT_CHANGED", "UNKNOWN_SERVER",
            "CONNECTION_EXPIRED", "CONNECTION_REVOKED")
        private val FAULTY = setOf("PROVIDER", "NOT_FOUND", "RATE_LIMIT", "UNKNOWN_TOOL", "TOOL_ERROR",
            "RATE_LIMITED", "REDIRECT", "EMPTY", "NO_REPLY", "MALFORMED", "UNSUPPORTED_VERSION", "TOO_LARGE",
            "NO_TOOLS", "TOO_MANY_TOOLS", "TOO_MANY_PAGES", "DUPLICATE_TOOL")
        private val FAULTY_FAMILIES = listOf("HTTP_", "SERVER_ERROR_")
        private val INPUT = setOf("INVALID_ARGUMENT", "INVALID_ARGUMENTS", "INVALID_ARGUMENT_JSON",
            "ARGUMENTS_TOO_LARGE", "NEEDS_APPROVAL", "ACCOUNT_REQUIRED", "DUPLICATE_READ_CALL")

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
            return key?.let { judge(it, arguments?.optString("contract").orEmpty(), record) }
        }

        private fun judge(key: String, contract: String, record: ToolExecutionRecord): ToolOutcome {
            if (record.success) return ToolOutcome(key, contract, Verdict.DONE, true)
            val receipt = json(record.output)
            val code = receipt?.optJSONObject("error")?.optString("code")
                ?: receipt?.optString("error_code") ?: record.output
            // An app whose sign-in ended answers "not found": the tool is there, only its account is not.
            val signIn = receipt?.has(SignInEnded.FIELD) == true
            val faulty = !signIn && (code in FAULTY || FAULTY_FAMILIES.any(code::startsWith))
            val verdict = when {
                code in INPUT -> Verdict.CORRECTABLE
                (faulty || signIn || code in ELSEWHERE) && EffectProof.holds(receipt) -> Verdict.REPLACEABLE
                else -> Verdict.FINAL
            }
            return ToolOutcome(key, contract, verdict, if (faulty) false else null)
        }

        private fun json(text: String): JSONObject? = runCatching { JSONObject(text) }.getOrNull()
    }
}
