package org.ecangi.agent.iaaa.mcp

import org.json.JSONArray
import org.json.JSONObject

/** The JSON-RPC 2.0 messages MCP uses. Pure: no network. */
internal object McpJsonRpc {
    data class Reply(val result: JSONObject?, val errorCode: Int?, val errorMessage: String?) {
        val failed: Boolean get() = errorCode != null
    }

    fun request(id: Long, method: String, params: JSONObject? = null): String =
        JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", method).apply {
            if (params != null) put("params", params)
        }.toString()

    fun notification(method: String): String =
        JSONObject().put("jsonrpc", "2.0").put("method", method).toString()

    /**
     * The reply to request [id]. [body] is either one JSON message or a server-sent-events stream whose
     * `data:` lines carry JSON messages; messages for other ids and server notifications are ignored.
     */
    fun reply(body: String, id: Long): Reply? {
        val trimmed = body.trim()
        val messages = if (trimmed.startsWith("{")) listOf(trimmed) else eventData(trimmed)
        for (text in messages) {
            val message = runCatching { JSONObject(text) }.getOrNull() ?: continue
            if (message.has("method") || message.opt("id") != id && message.optLong("id", -1) != id) continue
            val error = message.optJSONObject("error")
            if (error != null) return Reply(null, error.optInt("code", -1), error.optString("message").take(300))
            val result = message.optJSONObject("result") ?: return null   // neither result nor error: not a usable answer
            return Reply(result, null, null)
        }
        return null
    }

    private fun eventData(stream: String): List<String> {
        val out = mutableListOf<String>()
        val current = StringBuilder()
        for (line in stream.lines()) {
            when {
                line.startsWith("data:") -> current.append(line.removePrefix("data:").trimStart())
                line.isBlank() -> if (current.isNotEmpty()) { out += current.toString(); current.clear() }
            }
        }
        if (current.isNotEmpty()) out += current.toString()
        return out
    }

    fun strings(array: JSONArray?): List<String> =
        (0 until (array?.length() ?: 0)).mapNotNull { array?.optString(it)?.takeIf { s -> s.isNotEmpty() } }
}
