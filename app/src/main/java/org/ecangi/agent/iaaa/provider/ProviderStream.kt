package org.ecangi.agent.iaaa.provider

import okio.BufferedSource
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** Accumulate one OpenAI SSE turn. Nothing is published or executable before a terminal complete event. */
internal object ProviderStream {
    private const val MAX_LINE = 512L * 1024
    private const val MAX_TOTAL = 8L * 1024 * 1024
    private const val MAX_CALLS = 64

    private data class Call(var id: String = "", val name: StringBuilder = StringBuilder(),
                            val arguments: StringBuilder = StringBuilder())

    fun read(source: BufferedSource): JSONObject {
        val text = StringBuilder()
        val event = StringBuilder()
        val calls = sortedMapOf<Int, Call>()
        var usage: JSONObject? = null
        var finish: String? = null
        var total = 0L
        while (!source.exhausted()) {
            val line = source.readUtf8LineStrict(MAX_LINE)
            total += line.toByteArray(Charsets.UTF_8).size + 1L
            if (total > MAX_TOTAL) throw IOException("Provider stream exceeds the size limit")
            if (line.startsWith("data:")) {
                if (event.isNotEmpty()) event.append('\n')
                event.append(line.substring(5).trimStart())
                continue
            }
            if (line.isNotEmpty() || event.isEmpty()) continue
            val raw = event.toString()
            event.clear()
            if (raw == "[DONE]") {
                val end = finish ?: throw IOException("Provider stream ended without a finish reason")
                val message = JSONObject().put("content", text.toString())
                if (end == "tool_calls") {
                    if (calls.isEmpty()) throw IOException("Provider stream omitted tool calls")
                    message.put("tool_calls", JSONArray().apply { calls.values.forEach { call ->
                        if (call.id.isBlank() || call.name.isBlank()) throw IOException("Incomplete provider tool call")
                        // The arguments must be complete JSON before any tool can reach the existing gate.
                        if (runCatching { JSONObject(call.arguments.toString()) }.isFailure)
                            throw IOException("Incomplete provider tool arguments")
                        put(JSONObject().put("id", call.id).put("function", JSONObject()
                            .put("name", call.name.toString()).put("arguments", call.arguments.toString())))
                    } })
                }
                return JSONObject().put("choices", JSONArray().put(JSONObject().put("finish_reason", end)
                    .put("message", message))).also { usage?.let { u -> it.put("usage", u) } }
            }
            val json = try { JSONObject(raw) } catch (_: Exception) { throw IOException("Provider stream event was not readable") }
            compatibleEnvelopeFailure(json)?.let { throw it }
            json.optJSONObject("usage")?.let { usage = it }
            val choices = json.optJSONArray("choices") ?: continue
            if (choices.length() > 1) throw IOException("Unexpected multiple provider choices")
            val choice = choices.optJSONObject(0) ?: continue
            if (choice.optInt("index", 0) != 0 || finish != null) throw IOException("Unexpected provider stream choice")
            val delta = choice.optJSONObject("delta") ?: JSONObject()
            val reason = choice.optString("finish_reason").takeUnless { it.isBlank() || it == "null" }
            if (reason == "content_filter" || (!delta.isNull("refusal") && delta.optString("refusal").isNotBlank()))
                throw CompatibleRefusal()
            if (reason == "error") throw CompatibleHttpError(400)
            if (!delta.isNull("content")) text.append(delta.optString("content"))
            val pieces = delta.optJSONArray("tool_calls") ?: JSONArray()
            for (i in 0 until pieces.length()) {
                val piece = pieces.getJSONObject(i)
                val index = piece.optInt("index", -1)
                if (index !in 0 until MAX_CALLS) throw IOException("Invalid provider tool index")
                val call = calls.getOrPut(index) { Call() }
                val id = piece.optString("id")
                if (id.isNotBlank()) {
                    if (call.id.isNotEmpty() && call.id != id) throw IOException("Provider changed tool identity")
                    call.id = id
                }
                piece.optJSONObject("function")?.let { f ->
                    call.name.append(f.optString("name"))
                    call.arguments.append(f.optString("arguments"))
                }
            }
            finish = reason
        }
        throw IOException("Provider stream was interrupted")
    }
}
