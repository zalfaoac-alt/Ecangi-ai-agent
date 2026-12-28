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
        val messages = if (trimmed.startsWith("{")) listOf(trimmed) else eventData(body)
        for (text in messages) {
            val message = runCatching { JSONObject(text) }.getOrNull() ?: continue
            if (message.has("method")) continue                                  // a server request or notification
            if (!sameId(message.opt("id"), id)) continue                          // another request's reply
            // A reply for this id that breaks the protocol is not an answer: wrong version, both or neither outcome.
            if (message.opt("jsonrpc") != "2.0") return null
            if (message.has("error") == message.has("result")) return null
            if (message.has("error")) {
                val error = message.optJSONObject("error") ?: return null
                val code = when (val raw = error.opt("code")) {
                    is Int -> raw
                    is Long -> raw.takeIf { it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() }?.toInt()
                    else -> null
                } ?: return null
                val explanation = error.opt("message") as? String ?: return null
                return Reply(null, code, explanation.take(300))
            }
            val result = message.optJSONObject("result") ?: return null
            return Reply(result, null, null)
        }
        return null
    }

    /** The id must be a JSON integer equal to ours: no string "1", no 1.0, no other coercion. */
    private fun sameId(value: Any?, id: Long): Boolean = (value is Int || value is Long) &&
        (value as Number).toLong() == id

    private fun eventData(stream: String): List<String> {
        // EOF is not an event delimiter. Incomplete trailing events cannot certify a reply.
        val normal = stream.replace("\r\n", "\n").replace('\r', '\n')
        return normal.split("\n\n").dropLast(1).mapNotNull { event ->
            event.lineSequence().filter { it.startsWith("data:") }
                .map { it.removePrefix("data:").removePrefix(" ") }
                .joinToString("\n").takeIf { it.isNotBlank() }
        }
    }

    fun strings(array: JSONArray?): List<String> =
        (0 until (array?.length() ?: 0)).mapNotNull { array?.optString(it)?.takeIf { s -> s.isNotEmpty() } }
}
