package org.ecangi.agent.iaaa.mcp

import org.json.JSONObject

/** Every reason to refuse a call before any request is made, from the owner's CURRENT stored state. */
internal class McpRefusal(
    private val store: McpStore,
    private val assess: (McpServer, ToolRecord) -> McpTrust.Assessment
) {
    fun check(
        serverId: String, tool: String, arguments: JSONObject, mode: McpHub.Mode, contract: String
    ): McpHub.Outcome? {
        val server = store.find(serverId)
        val record = server?.tools?.firstOrNull { it.name == tool }
        return when {
            server == null -> McpHub.Outcome(false, "UNKNOWN_SERVER")
            record == null -> McpHub.Outcome(false, "UNKNOWN_TOOL")
            else -> toolState(server, record, mode, contract, arguments) ?: argumentsState(record, arguments)
        }
    }

    private fun toolState(
        server: McpServer, record: ToolRecord, mode: McpHub.Mode, contract: String, arguments: JSONObject
    ): McpHub.Outcome? {
        val color = assess(server, record).color
        val code = when {
            color == McpColor.RED -> "RED_TOOL"   // first: a forbidden tool is never reported as merely out of date
            record.contractHash != contract -> "CONTRACT_CHANGED"
            mode == McpHub.Mode.READ && color != McpColor.GREEN -> "NEEDS_APPROVAL"
            arguments.toString().length > McpHub.MAX_ARGUMENTS -> "ARGUMENTS_TOO_LARGE"
            else -> null
        }
        return code?.let { McpHub.Outcome(false, it) }
    }

    private fun argumentsState(record: ToolRecord, arguments: JSONObject): McpHub.Outcome? {
        val reason = McpSchema.violation(record.schema, arguments)
        return when {
            reason != null -> McpHub.Outcome(false,
                if (reason == "SCHEMA_UNAVAILABLE") reason else "INVALID_ARGUMENTS", reason)
            record.readOnlyHint != true && McpFinancial.argumentsLookFinancial(arguments) ->
                McpHub.Outcome(false, "FINANCIAL_BLOCKED")
            McpFinancial.privateInput(arguments) -> McpHub.Outcome(false, "PRIVATE_INPUT_BLOCKED")
            else -> null
        }
    }
}
