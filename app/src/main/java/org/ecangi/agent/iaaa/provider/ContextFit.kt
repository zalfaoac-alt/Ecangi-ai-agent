package org.ecangi.agent.iaaa.provider

import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.StructuredReplyScope
import org.ecangi.agent.iaaa.ToolLimitEnding
import org.json.JSONArray
import org.json.JSONObject

/**
 * MOD-14: a request larger than the model accepts used to end in a refusal. Eagle now sends the same request again
 * without its least needed parts, in this order: long results of earlier steps, then the oldest messages. Its rules,
 * his
 * question as he wrote it and the newest results always stay whole. The model is told what is missing, and so is he.
 */
internal object ContextFit {
    private const val KEPT_RESULTS = 2
    private const val SHORT_RESULT = 800
    private const val CUT = " […shortened by Eagle: the request was too long for this model]"

    /** Pure: ever shorter forms of [messages]; empty when nothing may be left out. */
    fun shorter(messages: JSONArray): List<JSONArray> {
        val all = (0 until messages.length()).map { messages.getJSONObject(it) }
        val brief = briefResults(all)
        // What was said before his question; the question itself and the work on it are never touched.
        val question = all.indexOfLast { it.optString("role") == "user" && !correction(all, it) }
        val earlier = all.indices.filter { it < question && all[it].optString("role") in setOf("user", "assistant") }
        val halves = generateSequence(earlier.size / 2) { gone -> (gone + (earlier.size - gone + 1) / 2).takeIf { it > gone && it <= earlier.size } }
            .filter { it > 0 }.toList()
        val forms = listOf(brief) + halves.map { gone -> without(brief, earlier.take(gone).toSet()) }
        return forms.map { JSONArray(it) }.filter { it.toString() != messages.toString() }.distinctBy { it.toString() }
    }

    /** Eagle's own corrections are written under his role after work has begun; his question stands before that work. */
    private fun correction(all: List<JSONObject>, message: JSONObject): Boolean {
        val at = all.indexOf(message)
        val firstWork = all.indexOfFirst { it.has("tool_calls") }
        return firstWork in 0 until at
    }

    private fun briefResults(all: List<JSONObject>): List<JSONObject> {
        val old = all.indices.filter { all[it].optString("role") == "tool" }.dropLast(KEPT_RESULTS).toSet()
        return all.mapIndexed { i, m ->
            val text = m.optString("content")
            if (i !in old || text.length <= SHORT_RESULT + CUT.length) m
            else JSONObject(m.toString()).put("content", text.take(SHORT_RESULT).dropLastWhile(Char::isHighSurrogate) + CUT)
        }
    }

    private fun without(all: List<JSONObject>, gone: Set<Int>): List<JSONObject> {
        val note = JSONObject().put("role", "system").put("content", "The oldest ${gone.size} messages of this conversation were left " +
            "out because the request was too long for this model. If the answer depends on them, say so; never guess what they said.")
        return all.withIndex().filter { it.index !in gone }.flatMap { (i, m) -> if (i == gone.max() + 1) listOf(note, m) else listOf(m) }
    }

    /** Sends [messages]; when they are too long, their shorter forms one after the other. A refusal for size costs nothing. */
    suspend fun complete(messages: JSONArray, ownerWords: String, ask: suspend (JSONArray) -> ModelTurn): ModelTurn {
        val tooLarge = try { return ask(messages) } catch (e: RequestTooLarge) { e }
        // A machine proof must not silently change when authorized evidence cannot fit the selected model.
        if (StructuredReplyScope.active()) throw tooLarge
        for (form in shorter(messages)) {
            val turn = try { ask(form) } catch (_: RequestTooLarge) { continue }
            return told(turn, ownerWords)
        }
        throw tooLarge
    }

    private fun told(turn: ModelTurn, ownerWords: String): ModelTurn {
        val text = turn.content
        return if (text.isNullOrBlank() || turn.toolCalls.isNotEmpty()) turn
            else turn.copy(content = BackupRoute.marked(text, notice(ToolLimitEnding.languageOf(ownerWords))))
    }

    internal fun notice(language: String): String = when (language) {
        "ar" -> "⚠️ المحادثة أطول مما يتسع له هذا النموذج، فأجبت دون أقدم أجزائها."
        "fr" -> "⚠️ La conversation dépasse ce que ce modèle accepte : j’ai répondu sans ses parties les plus anciennes."
        else -> "⚠️ This conversation is longer than this model accepts, so I answered without its oldest parts."
    }

    /** Pure: does a service's refusal say that the request was too long? Only its status and its own code or limit decide. */
    fun saysTooLong(status: Int, raw: String): Boolean = status == PAYLOAD_TOO_LARGE ||
        status == BAD_REQUEST && ("context_length_exceeded" in raw || "maximum context length" in raw)

    private const val PAYLOAD_TOO_LARGE = 413
    private const val BAD_REQUEST = 400
}
