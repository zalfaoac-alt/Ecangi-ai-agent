package org.ecangi.agent.iaaa.provider

import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.StructuredReplyScope
import org.ecangi.agent.iaaa.ToolLimitEnding
import org.json.JSONArray
import org.json.JSONObject

/**
 * MOD-14: a request larger than the model accepts used to end in a refusal. Eagle now sends the same request again
 * without its least needed parts, in this order: long results of earlier steps, the end of a very long newest result,
 * then the oldest messages. Its rules and his question as he wrote it always stay whole. The model is told what is
 * missing, and so is he.
 */
internal object ContextFit {
    private const val KEPT_RESULTS = 2
    private const val SHORT_RESULT = 800
    /**
     * A newest result beyond this, such as a whole book of a page, is cut before any word of his is left out; the
     * second only at the very end.
     */
    private const val LONG_RESULT = 24_000
    private const val LAST_RESULT = 8_000
    private const val CUT = " […shortened by Eagle: the request was too long for this model]"

    /** Pure: ever shorter forms of [messages]; empty when nothing may be left out. */
    fun shorter(messages: JSONArray): List<JSONArray> {
        val all = (0 until messages.length()).map { messages.getJSONObject(it) }
        val old = briefResults(all)
        val brief = old.map { short(it, LONG_RESULT) }
        // What was said before his question; the question itself and the work on it are never touched.
        val question = all.indexOfLast { it.optString("role") == "user" && !correction(all, it) }
        val earlier = all.indices.filter { it < question && all[it].optString("role") in setOf("user", "assistant") }
        val halves = generateSequence(earlier.size / 2) { gone -> (gone + (earlier.size - gone + 1) / 2).takeIf {
            it > gone && it <= earlier.size } }
            .filter { it > 0 }.toList()
        val forms = listOf(old, brief) + halves.map { gone -> without(brief, earlier.take(gone).toSet()) } +
            listOf(old.map { short(it, LAST_RESULT) }.let { last -> if (earlier.isEmpty()) last else
                without(last, earlier.toSet()) })
        return forms.map { JSONArray(it) }.filter { it.toString() != messages.toString() }.distinctBy { it.toString() }
    }

    /**
     * Eagle's own corrections are written under his role after work has begun; his question stands before that work.
     */
    private fun correction(all: List<JSONObject>, message: JSONObject): Boolean {
        val at = all.indexOf(message)
        val firstWork = all.indexOfFirst { it.has("tool_calls") }
        return firstWork in 0 until at
    }

    private fun briefResults(all: List<JSONObject>): List<JSONObject> {
        val old = all.indices.filter { all[it].optString("role") == "tool" }.dropLast(KEPT_RESULTS).toSet()
        return all.mapIndexed { i, m -> if (i in old) short(m, SHORT_RESULT) else m }
    }

    private fun short(m: JSONObject, most: Int): JSONObject {
        val text = m.optString("content")
        return if (m.optString("role") != "tool" || text.length <= most + CUT.length) m
            else JSONObject(m.toString()).put("content", text.take(most).dropLastWhile(Char::isHighSurrogate) + CUT)
    }

    private fun without(all: List<JSONObject>, gone: Set<Int>): List<JSONObject> {
        val note = JSONObject().put("role", "system").put("content",
            "The oldest ${gone.size} messages of this conversation were left " +
            "out because the request was too long for this model. If the answer depends on them, say so; never guess what they said.")
        return all.withIndex().filter { it.index !in gone }.flatMap {
            (i, m) -> if (i == gone.max() + 1) listOf(note, m) else listOf(m) }
    }

    /**
     * Sends [messages]; when they are too long, their shorter forms one after the other. A refusal for size costs
     * nothing.
     */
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
        "ar" -> "⚠️ المحادثة أطول مما يتسع له هذا النموذج، فأجبت دون بعض أجزائها الأقدم أو الأطول."
        "fr" -> "⚠️ La conversation dépasse ce que ce modèle accepte : j’ai répondu sans certaines de ses parties " +
            "les plus anciennes ou les plus longues."
        else -> "⚠️ This conversation is longer than this model accepts, so I answered without some of its oldest " +
            "or longest parts."
    }

    /**
     * Pure: does a service's refusal say that the request was too long? Only its status and its own code or limit
     * decide.
     */
    fun saysTooLong(status: Int, raw: String): Boolean = status == PAYLOAD_TOO_LARGE ||
        status == BAD_REQUEST && TOO_LONG.any { it in raw }

    /** The code or the sentence each kind of service uses: OpenAI and its likes, llama.cpp, Gemini, Claude. */
    private val TOO_LONG = listOf("context_length_exceeded", "maximum context length", "exceed_context_size_error",
        "exceeds the available context size",
        "input token count", "prompt is too long")
    private const val PAYLOAD_TOO_LARGE = 413
    private const val BAD_REQUEST = 400
}
