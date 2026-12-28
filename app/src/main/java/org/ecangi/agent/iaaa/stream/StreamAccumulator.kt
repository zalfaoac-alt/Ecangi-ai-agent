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
            val json = JSONObject(data)
            org.ecangi.agent.iaaa.provider.compatibleEnvelopeFailure(json)?.let { throw it }
            val choices = json.optJSONArray("choices")
            if (choices != null && choices.length() > 1) throw IOException("Unexpected multiple model choices")
            choices?.optJSONObject(0)?.let(::take) ?: false
        } catch (e: JSONException) {
            throw IOException("Model stream was garbled on the way", e)   // like a cut one: the caller may ask again
        }
    }

    private fun take(choice: JSONObject): Boolean {
        val reason = if (choice.isNull("finish_reason")) null else choice.getString("finish_reason")
        val delta = choice.optJSONObject("delta") ?: JSONObject()
        org.ecangi.agent.iaaa.provider.badEnding(reason, delta)?.let { throw it }
        if (finished) {
            if (reason != null && reason != finishReason ||
                !delta.isNull("content") && delta.optString("content").isNotEmpty() ||
                !delta.isNull("reasoning_content") && delta.optString("reasoning_content").isNotEmpty() ||
                (delta.optJSONArray("tool_calls")?.length() ?: 0) != 0)
                throw IOException("Unexpected data after model stream ended")
            return false
        }
        if (reason != null) {
            finishReason = reason
            finished = true
        }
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
            val index = when (val raw = piece.opt("index")) {
                null, JSONObject.NULL -> i.toLong()
                is Int -> raw.toLong()
                is Long -> raw
                else -> throw IOException("Invalid model tool index")
            }
            if (index !in 0L..63L) throw IOException("Invalid model tool index")
            val call = calls.getOrPut(index.toInt()) { PartialCall() }
            if (piece.optString("id").isNotEmpty()) {
                val received = piece.opt("id") as? String ?: throw IOException("Invalid model tool id")
                if (call.id.isNotEmpty() && call.id != received) throw IOException("Model changed tool identity")
                call.id = received
            }
            val function = piece.optJSONObject("function") ?: continue
            if (function.optString("name").isNotEmpty()) call.name = function.getString("name")
            call.arguments.append(function.optString("arguments"))
        }
    }

    /** The finished turn. A stream that stopped before its end is an I/O failure, so the caller may retry it. */
    fun turn(): ModelTurn {
        if (!finished) throw IOException("Model stream ended before its end marker")
        // A cut-off tool-call payload is not safe to run (same rule as a whole reply that hit the length limit).
        if (calls.isNotEmpty() && finishReason !in setOf("length", "stop", "tool_calls"))
            throw IOException("Missing valid model tool-call ending")
        if (finishReason == "tool_calls" && calls.isEmpty()) throw IOException("Missing streamed tool call")
        val parsed = if (finishReason == "length") emptyList() else calls.values.map {
            if (it.id.isBlank() || it.name.isBlank() ||
                runCatching { JSONObject(it.arguments.toString()) }.isFailure)
                throw IOException("Malformed streamed tool call")
            NativeToolCall(it.id, it.name, it.arguments.toString())
        }
        if (parsed.map { it.id }.toSet().size != parsed.size) throw IOException("Duplicate model tool identity")
        return ModelTurn(
            content = content.toString().takeIf { it.isNotEmpty() || parsed.isEmpty() },
            toolCalls = parsed,
            reasoningContent = reasoning.toString().takeIf { it.isNotEmpty() },
            finishReason = finishReason
        )
    }
}
