package org.ecangi.agent.iaaa.stream

import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

/** Builds one [ModelTurn] from the "data:" lines of an OpenAI-style chat stream. */
class StreamAccumulator {
    val content = StringBuilder()
    private val reasoning = StringBuilder()
    private val calls = sortedMapOf<Int, PartialCall>()
    private var finishReason: String? = null
    var finished = false
        private set

    private class PartialCall(
        var id: String = "",
        var name: String = "",
        val arguments: StringBuilder = StringBuilder()
    )

    /** Takes one data payload; true when the visible reply text grew. */
    fun accept(data: String): Boolean {
        if (data == "[DONE]") {
            finished = true
            return false
        }
        return try {
            JSONObject(data).optJSONArray("choices")?.optJSONObject(0)?.let(::take) ?: false
        } catch (e: JSONException) {
            throw IOException("Model stream was garbled on the way", e)   // like a cut one: the caller may ask again
        }
    }

    private fun take(choice: JSONObject): Boolean {
        if (!choice.isNull("finish_reason")) {
            finishReason = choice.getString("finish_reason")
            finished = true
        }
        val delta = choice.optJSONObject("delta") ?: return false
        if (!delta.isNull("reasoning_content")) reasoning.append(delta.getString("reasoning_content"))
        readCalls(delta)
        val piece = if (delta.isNull("content")) null else delta.getString("content")
        piece?.let { content.append(it) }
        return piece != null
    }

    private fun readCalls(delta: JSONObject) {
        val array = delta.optJSONArray("tool_calls") ?: return
        for (i in 0 until array.length()) {
            val piece = array.getJSONObject(i)
            val call = calls.getOrPut(piece.optInt("index", i)) { PartialCall() }
            if (piece.optString("id").isNotEmpty()) call.id = piece.getString("id")
            val function = piece.optJSONObject("function") ?: continue
            if (function.optString("name").isNotEmpty()) call.name = function.getString("name")
            call.arguments.append(function.optString("arguments"))
        }
    }

    /** The finished turn. A stream that stopped before its end is an I/O failure, so the caller may retry it. */
    fun turn(): ModelTurn {
        if (!finished) throw IOException("Model stream ended before its end marker")
        // A cut-off tool-call payload is not safe to run (same rule as a whole reply that hit the length limit).
        val parsed = if (finishReason == "length") emptyList() else calls.values.map {
            if (it.id.isEmpty() || it.name.isEmpty()) throw IOException("Malformed streamed tool call")
            NativeToolCall(it.id, it.name, it.arguments.toString())
        }
        return ModelTurn(
            content = content.toString().takeIf { it.isNotEmpty() || parsed.isEmpty() },
            toolCalls = parsed,
            reasoningContent = reasoning.toString().takeIf { it.isNotEmpty() },
            finishReason = finishReason
        )
    }
}
