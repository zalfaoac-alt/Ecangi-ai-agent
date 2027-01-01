package org.ecangi.agent.iaaa.provider

import okio.BufferedSource
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

private const val DATA_PREFIX_LENGTH = 5

/** Accumulate one OpenAI SSE turn. Nothing is final or executable before a terminal complete event. */
internal object ProviderStream {
    private const val MAX_LINE = 512L * 1024
    private const val MAX_TOTAL = 8L * 1024 * 1024
    private const val MAX_CALLS = 64

    private fun integerIndex(value: Any?): Int {
        val number = when (value) {
            is Int -> value.toLong()
            is Long -> value
            else -> throw IOException("Invalid provider tool index")
        }
        if (number !in 0L until MAX_CALLS.toLong()) throw IOException("Invalid provider tool index")
        return number.toInt()
    }

    private data class Call(var id: String = "", val name: StringBuilder = StringBuilder(),
                            val arguments: StringBuilder = StringBuilder())

    /** The tool calls of one turn, put together from their pieces, by their place in it. */
    private class Calls {
        private val byIndex = sortedMapOf<Int, Call>()
        private var unnumbered = false
        val none get() = byIndex.isEmpty()

        fun append(pieces: JSONArray) {
            for (i in 0 until pieces.length()) {
                val piece = pieces.getJSONObject(i)
                val index = if (piece.isNull("index")) whole(piece) else integerIndex(piece.opt("index"))
                if (index !in 0 until MAX_CALLS || piece.isNull("index") != unnumbered)
                    throw IOException("Invalid provider tool index")
                val call = byIndex.getOrPut(index) { Call() }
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

        /** The place of a call sent without a number: only a whole call that is new can be told from the others. */
        private fun whole(piece: JSONObject): Int {
            if (byIndex.isEmpty()) unnumbered = true
            val id = piece.optString("id")
            val function = piece.optJSONObject("function")
            val new = id.isNotBlank() && byIndex.values.none { it.id == id }
            val said = function?.optString("name").orEmpty().isNotBlank() &&
                readable(function?.optString("arguments").orEmpty())
            if (!new || !said) throw IOException("Incomplete provider tool call")
            return byIndex.size
        }

        private fun readable(arguments: String): Boolean = runCatching { JSONObject(arguments) }.isSuccess

        fun completed(): JSONArray {
            if (byIndex.isEmpty()) throw IOException("Provider stream omitted tool byIndex")
            if (byIndex.values.map { it.id }.toSet().size != byIndex.size)
                throw IOException("Duplicate provider tool identity")
            return JSONArray().apply { byIndex.values.forEach { put(completedCall(it)) } }
        }

        private fun completedCall(call: Call): JSONObject {
            if (call.id.isBlank() || call.name.isBlank()) throw IOException("Incomplete provider tool call")
            // The arguments must be complete JSON before any tool can reach the existing gate.
            if (!readable(call.arguments.toString()))
                throw IOException("Incomplete provider tool arguments")
            return JSONObject().put("id", call.id).put("function", JSONObject()
                .put("name", call.name.toString()).put("arguments", call.arguments.toString()))
        }
    }

    private class TurnState(private val onText: (String) -> Unit) {
        val text = StringBuilder()
        val calls = Calls()
        var usage: JSONObject? = null
        var finish: String? = null

        fun event(raw: String) {
            val json = parseEvent(raw)
            refuse(compatibleEnvelopeFailure(json))
            json.optJSONObject("usage")?.let { usage = it }
            val choice = singleChoice(json.optJSONArray("choices")) ?: return
            val delta = choice.optJSONObject("delta") ?: JSONObject()
            val reason = choice.optString("finish_reason").takeUnless { it.isBlank() || it == "null" }
            refuse(badEnding(reason, delta))
            val ended = finish != null
            if (choice.has("index") && integerIndex(choice.opt("index")) != 0 || ended && !empty(reason, delta))
                throw IOException("Unexpected provider stream choice")
            if (ended) return
            if (!delta.isNull("content")) delta.optString("content").takeIf { it.isNotEmpty() }?.let {
                text.append(it)
                onText(text.toString())
            }
            calls.append(delta.optJSONArray("tool_calls") ?: JSONArray())
            finish = reason
        }

        private fun refuse(problem: IOException?) { if (problem != null) throw problem }

        /** Some services close with a chunk for their accounts: the same ending again, or none, and nothing said. */
        private fun empty(reason: String?, delta: JSONObject): Boolean =
            (reason == null || reason == finish) && (delta.isNull("content") || delta.optString("content").isEmpty()) &&
                (delta.optJSONArray("tool_calls")?.length() ?: 0) == 0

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

        fun complete(): JSONObject {
            val end = finish ?: throw IOException("Provider stream ended without a finish reason")
            val message = JSONObject().put("content", text.toString())
            // Some services end a turn that asks for tools with "stop". A cut turn ("length") never runs one.
            if (end == "tool_calls" || end == "stop" && !calls.none) message.put("tool_calls", calls.completed())
            return JSONObject().put("choices", JSONArray().put(JSONObject().put("finish_reason", end)
                .put("message", message))).also { usage?.let { u -> it.put("usage", u) } }
        }
    }

    /** [onText] sees the text as far as it has arrived; it is a draft, and tool calls are never part of it. */
    fun read(source: BufferedSource, onText: (String) -> Unit = {}): JSONObject {
        val state = TurnState(onText)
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
