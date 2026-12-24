package org.ecangi.agent.iaaa.provider

import okio.BufferedSource
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

private const val DATA_PREFIX_LENGTH = 5
private const val HTTP_BAD_REQUEST = 400

/** Accumulate one OpenAI SSE turn. Nothing is published or executable before a terminal complete event. */
internal object ProviderStream {
    private const val MAX_LINE = 512L * 1024
    private const val MAX_TOTAL = 8L * 1024 * 1024
    private const val MAX_CALLS = 64

    private data class Call(var id: String = "", val name: StringBuilder = StringBuilder(),
                            val arguments: StringBuilder = StringBuilder())

    private class TurnState {
        val text = StringBuilder()
        val calls = sortedMapOf<Int, Call>()
        var usage: JSONObject? = null
        var finish: String? = null

        fun event(raw: String) {
            val json = parseEvent(raw)
            compatibleEnvelopeFailure(json)?.let { throw it }
            json.optJSONObject("usage")?.let { usage = it }
            val choice = singleChoice(json.optJSONArray("choices")) ?: return
            if (choice.optInt("index", 0) != 0 || finish != null)
                throw IOException("Unexpected provider stream choice")
            val delta = choice.optJSONObject("delta") ?: JSONObject()
            val reason = choice.optString("finish_reason").takeUnless { it.isBlank() || it == "null" }
            guardRefusal(reason, delta)
            if (!delta.isNull("content")) text.append(delta.optString("content"))
            appendCalls(delta.optJSONArray("tool_calls") ?: JSONArray())
            finish = reason
        }

        private fun parseEvent(raw: String): JSONObject = try {
            JSONObject(raw)
        } catch (_: Exception) {
            throw IOException("Provider stream event was not readable")
        }

        private fun singleChoice(choices: JSONArray?): JSONObject? {
            if (choices == null) return null
            if (choices.length() > 1) throw IOException("Unexpected multiple provider choices")
            return choices.optJSONObject(0)
        }

        private fun guardRefusal(reason: String?, delta: JSONObject) {
            if (reason == "content_filter" || (!delta.isNull("refusal") && delta.optString("refusal").isNotBlank()))
                throw CompatibleRefusal()
            if (reason == "error") throw CompatibleHttpError(HTTP_BAD_REQUEST)
        }

        private fun appendCalls(pieces: JSONArray) {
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
        }

        fun complete(): JSONObject {
            val end = finish ?: throw IOException("Provider stream ended without a finish reason")
            val message = JSONObject().put("content", text.toString())
            if (end == "tool_calls") message.put("tool_calls", completedCalls())
            return JSONObject().put("choices", JSONArray().put(JSONObject().put("finish_reason", end)
                .put("message", message))).also { usage?.let { u -> it.put("usage", u) } }
        }

        private fun completedCalls(): JSONArray {
            if (calls.isEmpty()) throw IOException("Provider stream omitted tool calls")
            return JSONArray().apply { calls.values.forEach { put(completedCall(it)) } }
        }

        private fun completedCall(call: Call): JSONObject {
            if (call.id.isBlank() || call.name.isBlank()) throw IOException("Incomplete provider tool call")
            // The arguments must be complete JSON before any tool can reach the existing gate.
            if (runCatching { JSONObject(call.arguments.toString()) }.isFailure)
                throw IOException("Incomplete provider tool arguments")
            return JSONObject().put("id", call.id).put("function", JSONObject()
                .put("name", call.name.toString()).put("arguments", call.arguments.toString()))
        }
    }

    fun read(source: BufferedSource): JSONObject {
        val state = TurnState()
        val event = StringBuilder()
        var total = 0L
        while (!source.exhausted()) {
            val line = source.readUtf8LineStrict(MAX_LINE)
            total += line.toByteArray(Charsets.UTF_8).size + 1L
            if (total > MAX_TOTAL) throw IOException("Provider stream exceeds the size limit")
            if (line.startsWith("data:")) {
                if (event.isNotEmpty()) event.append('\n')
                event.append(line.substring(DATA_PREFIX_LENGTH).trimStart())
            } else if (line.isEmpty() && event.isNotEmpty()) {
                val raw = event.toString()
                event.clear()
                if (raw == "[DONE]") return state.complete()
                state.event(raw)
            }
        }
        throw IOException("Provider stream was interrupted")
    }
}
