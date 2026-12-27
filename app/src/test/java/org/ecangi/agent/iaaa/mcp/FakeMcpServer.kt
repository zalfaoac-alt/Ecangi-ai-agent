package org.ecangi.agent.iaaa.mcp

import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject

/** A small MCP server that lives inside an OkHttp interceptor: no network, fully scripted. Test helper only. */
internal class FakeMcpServer(
    var tools: List<JSONObject> = emptyList(),
    var version: String = "2025-11-25",
    var pageSize: Int = 100,
    var onCall: (String, JSONObject) -> Pair<Boolean, String> = { _, _ -> false to "ok" }
) : Interceptor {
    val methods = mutableListOf<String>()
    val authHeaders = mutableListOf<String?>()
    val sessionHeaders = mutableListOf<String?>()
    val protocolHeaders = mutableListOf<String?>()
    var status = 200
    var sse = false
    var withTools = true
    var bigBody = 0
    var callStatus: Int? = null
    /** The server acts, then answers the call with this JSON-RPC error. */
    var callError: Int? = null
    var emptyCallResult = false
    /** The server forgets the open session just before its next [forgetBefore] request, once. */
    var forgetBefore: String? = null

    fun client(): OkHttpClient = OkHttpClient.Builder().addInterceptor(this).followRedirects(false).build()

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val buffer = Buffer().also { request.body!!.writeTo(it) }
        val message = JSONObject(buffer.readUtf8())
        val method = message.getString("method")
        methods += method
        authHeaders += request.header("Authorization")
        sessionHeaders += request.header("Mcp-Session-Id")
        protocolHeaders += request.header("MCP-Protocol-Version")
        if (method == "tools/call" && callStatus != null) return respond(request, callStatus!!, "")
        if (status != 200) return respond(request, status, "")
        if (method == forgetBefore) { forgetBefore = null; return respond(request, 404, "") }
        if (!message.has("id")) return respond(request, 202, "")
        val id = message.getLong("id")
        val params = message.optJSONObject("params") ?: JSONObject()
        if (method == "tools/call" && callError != null) return respond(request, 200, JSONObject().put("jsonrpc", "2.0")
            .put("id", id).put("error", JSONObject().put("code", callError).put("message", "late failure")).toString())
        val result = when (method) {
            "initialize" -> JSONObject().put("protocolVersion", version).put("capabilities",
                if (withTools) JSONObject().put("tools", JSONObject()) else JSONObject())
            "tools/list" -> page(params.optString("cursor"))
            "tools/call" -> if (emptyCallResult) JSONObject() else {
                val (error, text) = onCall(params.getString("name"), params.optJSONObject("arguments") ?: JSONObject())
                JSONObject().put("isError", error).put("content",
                    JSONArray().put(JSONObject().put("type", "text").put("text", text)))
            }
            else -> JSONObject()
        }
        val reply = JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", result).toString()
        val text = if (sse) "event: message\ndata: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/progress\"}\n\ndata: $reply\n\n" else reply
        return respond(request, 200, if (bigBody > 0) text + " ".repeat(bigBody) else text,
            if (method == "initialize") "sess-1" else null)
    }

    private fun page(cursor: String): JSONObject {
        val start = cursor.toIntOrNull() ?: 0
        val slice = tools.drop(start).take(pageSize)
        return JSONObject().put("tools", JSONArray(slice)).apply {
            if (start + pageSize < tools.size) put("nextCursor", (start + pageSize).toString())
        }
    }

    private fun respond(request: okhttp3.Request, code: Int, body: String, session: String? = null): Response =
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("m")
            .apply { if (session != null) header("Mcp-Session-Id", session) }
            .body(body.toResponseBody((if (sse) "text/event-stream" else "application/json").toMediaType())).build()

    companion object {
        fun tool(name: String, readOnly: Boolean? = null, description: String = "desc $name",
            schema: JSONObject = JSONObject().put("type", "object"),
                 destructive: Boolean? = null): JSONObject =
                 JSONObject().put("name", name).put("description", description)
            .put("inputSchema", schema).apply {
                if (readOnly != null || destructive != null) put("annotations", JSONObject().apply {
                    readOnly?.let { put("readOnlyHint", it) }; destructive?.let { put("destructiveHint", it) } })
            }
    }
}
