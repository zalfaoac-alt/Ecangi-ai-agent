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
    /**
     * [truncated]: the server's text was longer than Eagle keeps.
     * [unsupported]: the answer had non-text content Eagle cannot show.
     */
    data class CallResult(
        val isError: Boolean, val text: String, val truncated: Boolean = false, val unsupported: Boolean = false,
        val fullLength: Int = text.length
    )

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

    /** Reading the list changes nothing, so a session the server has ended is opened again once for it. */
    @Synchronized fun listTools(): List<McpToolDescriptor> = try { readTools() } catch (e: McpFailure) {
        if (e.code != ENDED) throw e
        session.id = null
        session.protocol = null
        initialize()
        readTools()
    }

    private fun readTools(): List<McpToolDescriptor> {
        check(ready) { "initialize first" }
        val tools = linkedMapOf<String, McpToolDescriptor>()
        var cursor: String? = null
        repeat(MAX_PAGES) {
            val params = cursor?.let { JSONObject().put("cursor", it) }
            val reply = rpc("tools/list", params)
            val rows: JSONArray = reply.optJSONArray("tools") ?: throw McpFailure("MALFORMED")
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
            val unclear = e.code in UNKNOWN_AFTER_SEND || e.code.startsWith("HTTP_5")
            throw if (unclear) McpFailure("OUTCOME_UNKNOWN", e.code, sent = true) else e
        }
        val content = reply.optJSONArray("content")
        val flag = reply.opt("isError")
        if (content == null || (flag != null && flag !is Boolean)) throw McpFailure("OUTCOME_UNKNOWN", sent = true)
        val (parts, unsupported) = readContent(content)
        val text = parts.joinToString("\n")
        val kept = if (text.length > MAX_TEXT) safeCut(text, MAX_TEXT) else text
        return CallResult(flag == true, kept, text.length > MAX_TEXT, unsupported, text.length)
    }

    /** The text parts, and whether anything else came with them; a malformed entry is an unknown outcome. */
    private fun readContent(content: JSONArray): Pair<List<String>, Boolean> {
        val parts = mutableListOf<String>()
        var unsupported = false
        for (i in 0 until content.length()) {
            val item = content.opt(i) as? JSONObject
            val type = item?.opt("type")
            val text = item?.opt("text") as? String
            when {
                type == "text" && text != null -> parts += text
                type is String && type != "text" -> unsupported = true
                else -> throw McpFailure("OUTCOME_UNKNOWN", sent = true)
            }
        }
        return parts to unsupported
    }

    /** Never cuts between the two halves of a surrogate pair. */
    private fun safeCut(text: String, limit: Int): String =
        text.take(limit).let { if (it.isNotEmpty() && it.last().isHighSurrogate()) it.dropLast(1) else it }

    private fun rpc(method: String, params: JSONObject?, required: Boolean = false): JSONObject {
        val id = next++
        val held = session.id != null
        val body = try {
            transport.post(session, McpJsonRpc.request(id, method, params), token(), replyTo = id)
        } catch (e: McpFailure) {
            // The protocol's own sign that a session is over: 404 to a request that carried its number.
            throw if (held && e.code == "HTTP_404") McpFailure(ENDED, sent = true) else e
        } ?: throw McpFailure("NO_REPLY", sent = true)
        val reply = McpJsonRpc.reply(body, id) ?: throw McpFailure("NO_REPLY", sent = true)
        if (reply.failed) throw McpFailure("SERVER_ERROR_${reply.errorCode}", sent = true)
        return reply.result ?: if (required) throw McpFailure("NO_REPLY", sent = true) else JSONObject()
    }

    companion object {
        val SUPPORTED = listOf("2025-11-25", "2025-06-18", "2025-03-26")
        const val ENDED = "SESSION_ENDED"
        private val UNKNOWN_AFTER_SEND = setOf("NETWORK", "NO_REPLY", "EMPTY", "TOO_LARGE", "CANCELLED", "MALFORMED")
        const val MAX_PAGES = 20
        const val MAX_TOOLS = 500
        const val MAX_TEXT = 20_000
    }
}
