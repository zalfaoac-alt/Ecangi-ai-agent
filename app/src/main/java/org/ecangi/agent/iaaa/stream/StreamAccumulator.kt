package org.ecangi.agent.iaaa.stream

import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.json.JSONArray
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
            val choices = streamField<JSONArray>(json, "choices")
            if (choices != null && choices.length() > 1) throw IOException("Unexpected multiple model choices")
            choices?.takeIf { it.length() > 0 }?.getJSONObject(0)?.let(::take) ?: false
        } catch (e: JSONException) {
            throw IOException("Model stream was garbled on the way", e)   // like a cut one: the caller may ask again
        }
    }

    private fun take(choice: JSONObject): Boolean {
        val reason = streamField<String>(choice, "finish_reason")
        // A known refusal or provider error retains priority over malformed optional payload fields.
        org.ecangi.agent.iaaa.provider.badEnding(reason, choice.optJSONObject("delta"))?.let { throw it }
        val delta = streamField<JSONObject>(choice, "delta") ?: JSONObject()
        val toolCalls = streamField<JSONArray>(delta, "tool_calls")
        val text = streamField<String>(delta, "content")
        val thought = streamField<String>(delta, "reasoning_content")
        if (finished) {
            val changedReason = reason != null && reason != finishReason
            val extraText = !text.isNullOrEmpty() || !thought.isNullOrEmpty()
            val extraCalls = (toolCalls?.length() ?: 0) != 0
            if (changedReason || extraText || extraCalls)
                throw IOException("Unexpected data after model stream ended")
            return false
        }
        if (reason != null) {
            finishReason = reason
            finished = true
        }
        thought?.let { reasoning.append(it) }
        readCalls(toolCalls)
        text?.let { content.append(it) }
        return text != null
    }

    private fun readCalls(array: JSONArray?) {
        if (array == null) return
        for (i in 0 until array.length()) {
            val piece = array.getJSONObject(i)
            val index = indexOf(piece, i)
            val call = calls.getOrPut(index) { PartialCall() }
            updateIdentity(piece, call)
            val function = streamField<JSONObject>(piece, "function") ?: continue
            readFunction(function, call)
        }
    }

    private fun indexOf(piece: JSONObject, default: Int): Int {
        val index = when (val raw = piece.opt("index")) {
            null, JSONObject.NULL -> default.toLong()
            is Int -> raw.toLong()
            is Long -> raw
            else -> throw IOException("Invalid model tool index")
        }
        if (index !in 0L..63L) throw IOException("Invalid model tool index")
        return index.toInt()
    }

    private fun updateIdentity(piece: JSONObject, call: PartialCall) {
        if (piece.optString("id").isEmpty()) return
        val received = piece.opt("id") as? String ?: throw IOException("Invalid model tool id")
        if (call.id.isNotEmpty() && call.id != received) throw IOException("Model changed tool identity")
        call.id = received
    }

    private fun readFunction(function: JSONObject, call: PartialCall) {
        val name = toolText(function, "name")
        val arguments = toolText(function, "arguments")
        // An already-identified operation cannot be swapped by a later delta.
        if (name.isNotEmpty() && call.name.isNotEmpty() && call.name != name)
            throw IOException("Model changed tool function")
        if (name.isNotEmpty()) call.name = name
        call.arguments.append(arguments)
    }

    private fun toolText(function: JSONObject, field: String): String {
        if (function.isNull(field)) return ""
        return function.opt(field) as? String ?: throw IOException("Invalid model tool $field")
    }

    private fun validateEnding() {
        // A cut-off tool-call payload is not safe to run (same rule as a whole reply that hit the length limit).
        if (calls.isNotEmpty() && finishReason !in setOf("length", "stop", "tool_calls"))
            throw IOException("Missing valid model tool-call ending")
        if (finishReason == "tool_calls" && calls.isEmpty()) throw IOException("Missing streamed tool call")
    }

    private fun verifiedCall(call: PartialCall): NativeToolCall {
        if (call.id.isBlank() || call.name.isBlank() ||
            runCatching { JSONObject(call.arguments.toString()) }.isFailure)
            throw IOException("Malformed streamed tool call")
        return NativeToolCall(call.id, call.name, call.arguments.toString())
    }

    /** The finished turn. A stream that stopped before its end is an I/O failure, so the caller may retry it. */
    fun turn(): ModelTurn {
        if (!finished) throw IOException("Model stream ended before its end marker")
        validateEnding()
        val parsed = if (finishReason == "length") emptyList() else calls.values.map(::verifiedCall)
        if (parsed.map { it.id }.toSet().size != parsed.size) throw IOException("Duplicate model tool identity")
        return ModelTurn(
            content = content.toString().takeIf { it.isNotEmpty() || parsed.isEmpty() },
            toolCalls = parsed,
            reasoningContent = reasoning.toString().takeIf { it.isNotEmpty() },
            finishReason = finishReason
        )
    }
}

private inline fun <reified T : Any> streamField(value: JSONObject, name: String): T? =
    if (value.isNull(name)) null else value.opt(name) as? T ?: throw IOException("Invalid model stream $name")
