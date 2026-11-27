package org.ecangi.agent.iaaa

import kotlinx.coroutines.CancellationException
import org.ecangi.agent.cleanv2.FilePickerHelper
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * When DeepSeek cannot answer (no connection to it, its servers fail, the balance is empty, the key is rejected),
 * the same conversation goes to Gemini — the key and host Eagle already uses for images — without tools, and
 * the answer says so. If Gemini fails too, the original DeepSeek error is reported unchanged.
 */
class GeminiFallbackProvider(
    private val primary: LLMProvider,
    private val gemini: suspend (String) -> String,
    private val geminiReady: () -> Boolean
) : LLMProvider {
    companion object {
        const val NOTE = "DeepSeek is unavailable right now, so Gemini answers without web search or tools. Start the " +
            "answer with one short line in the owner's language saying so (for example: «⚠️ رد احتياطي من Gemini بدون بحث»)."

        /** Pure: OpenAI-style messages → a Gemini request (system text, then user/model turns; tool results as text). */
        fun request(messages: JSONArray): String {
            val system = StringBuilder(NOTE)
            val contents = JSONArray()
            for (i in 0 until messages.length()) {
                val m = messages.optJSONObject(i) ?: continue
                val content = m.optString("content").takeIf { it.isNotBlank() && it != "null" } ?: continue
                when (m.optString("role")) {
                    "system" -> system.append("\n\n").append(content)
                    "assistant" -> contents.put(turn("model", content))
                    // Tool results can hold private data (calendar, notifications, memory): they never go to a second company.
                    "tool" -> contents.put(turn("user", "(A tool result is hidden in this backup answer.)"))
                    else -> contents.put(turn("user", content))
                }
            }
            return JSONObject().put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
                .put("contents", contents).toString()
        }

        private fun turn(role: String, text: String) =
            JSONObject().put("role", role).put("parts", JSONArray().put(JSONObject().put("text", text)))

        /**
         * Pure: should this failure go to Gemini now? Balance/key problems: at once. Server errors and timeouts: only
         * after DeepSeek was already retried [transientSoFar] times. No internet at all (Gemini cannot help) and
         * Eagle's own bad requests: never.
         */
        fun fallsBack(e: Throwable, transientSoFar: Int = TRANSIENT_TRIES): Boolean = when {
            e is CancellationException || e is java.net.UnknownHostException || e is java.net.ConnectException -> false
            e is DeepSeekKeyMissing || Regex("HTTP (401|402|403|429)").containsMatchIn(e.message.orEmpty()) -> true
            e is IOException && Regex("HTTP (400|404|422)").containsMatchIn(e.message.orEmpty()) -> false
            e is IOException -> transientSoFar >= TRANSIENT_TRIES  // server errors, timeouts, broken streams
            else -> false
        }
        const val TRANSIENT_TRIES = 3
    }
    private var transient = 0

    override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn = try {
        primary.complete(messages, tools, toolChoice).also { transient = 0 }
    } catch (e: Throwable) {
        if (e is IOException) transient++
        if (!fallsBack(e, transient) || !geminiReady()) throw e
        val text = try { FilePickerHelper.visionTextFromResponse(gemini(request(messages))) }
            catch (c: CancellationException) { throw c } catch (_: Throwable) { throw e }
        if (text.isBlank()) throw e
        ModelTurn(text, finishReason = "stop")
    }
}
