package org.ecangi.agent.iaaa.mcp

import org.json.JSONArray
import org.json.JSONObject

/** Talks to one remote MCP server: initialize, list tools (all pages), call a tool. */
internal class McpClient(
    private val serverId: String,
    private val url: String,
    private val transport: McpTransport = McpTransport(),
    private val token: () -> String? = { null }
) {
    data class CallResult(val isError: Boolean, val text: String)

    private val session = McpTransport.Session(url)
    private var next = 1L
    private var ready = false

    /** Negotiates the protocol revision; only revisions Eagle knows are accepted. */
    @Synchronized fun initialize(): String {
        val params = JSONObject().put("protocolVersion", SUPPORTED.first())
            .put("capabilities", JSONObject())
            .put("clientInfo", JSONObject().put("name", "Eagle").put("version", "1"))
        val reply = rpc("initialize", params)
        val version = reply.optString("protocolVersion")
        if (version !in SUPPORTED) throw McpFailure("UNSUPPORTED_VERSION")
        if (reply.optJSONObject("capabilities")?.has("tools") != true) throw McpFailure("NO_TOOLS")
        session.protocol = version
        transport.post(session, McpJsonRpc.notification("notifications/initialized"), token())
        ready = true
        return version
    }

    @Synchronized fun listTools(): List<McpToolDescriptor> {
        check(ready) { "initialize first" }
        val tools = linkedMapOf<String, McpToolDescriptor>()
        var cursor: String? = null
        repeat(MAX_PAGES) {
            val params = cursor?.let { JSONObject().put("cursor", it) }
            val reply = rpc("tools/list", params)
            val rows: JSONArray = reply.optJSONArray("tools") ?: JSONArray()
            for (i in 0 until rows.length()) {
                val tool = rows.optJSONObject(i)?.let { McpToolDescriptor.parse(serverId, it) } ?: continue
                if (tool.name in tools) throw McpFailure("DUPLICATE_TOOL")
                tools[tool.name] = tool
                if (tools.size > MAX_TOOLS) throw McpFailure("TOO_MANY_TOOLS")
            }
            cursor = reply.optString("nextCursor").takeIf { it.isNotEmpty() } ?: return tools.values.toList()
        }
        throw McpFailure("TOO_MANY_PAGES")
    }

    /**
     * A call may change things at the other end: it is never repeated by this class, whatever the outcome.
     * Success needs a well-formed result. Anything unclear after the request left is OUTCOME_UNKNOWN, never success.
     */
    @Synchronized fun callTool(name: String, arguments: JSONObject): CallResult {
        check(ready) { "initialize first" }
        val reply = try {
            rpc("tools/call", JSONObject().put("name", name).put("arguments", arguments), required = true)
        } catch (e: McpFailure) {
            throw if (e.code in UNKNOWN_AFTER_SEND || e.code.startsWith("HTTP_5")) McpFailure("OUTCOME_UNKNOWN") else e
        }
        val content = reply.optJSONArray("content")
        val flag = reply.opt("isError")
        if (content == null || (flag != null && flag !is Boolean)) throw McpFailure("OUTCOME_UNKNOWN")
        val text = (0 until content.length()).mapNotNull { content.optJSONObject(it) }
            .filter { it.optString("type") == "text" }.joinToString("\n") { it.optString("text") }
        return CallResult(flag == true, text.take(MAX_TEXT))
    }

    private fun rpc(method: String, params: JSONObject?, required: Boolean = false): JSONObject {
        val id = next++
        val body = transport.post(session, McpJsonRpc.request(id, method, params), token())
            ?: throw McpFailure("NO_REPLY")
        val reply = McpJsonRpc.reply(body, id) ?: throw McpFailure("NO_REPLY")
        if (reply.failed) throw McpFailure("SERVER_ERROR_${reply.errorCode}")
        return reply.result ?: if (required) throw McpFailure("NO_REPLY") else JSONObject()
    }

    companion object {
        val SUPPORTED = listOf("2025-11-25", "2025-06-18", "2025-03-26")
        private val UNKNOWN_AFTER_SEND = setOf("NETWORK", "NO_REPLY", "EMPTY", "TOO_LARGE", "CANCELLED", "MALFORMED")
        const val MAX_PAGES = 20
        const val MAX_TOOLS = 500
        const val MAX_TEXT = 20_000
    }
}
