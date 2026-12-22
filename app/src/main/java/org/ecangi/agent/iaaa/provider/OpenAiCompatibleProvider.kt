package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.awaitCancellable
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Counts one provider's cost: [before] throws when the owner's budget is reached, [after] records a reply. */
interface ModelMeter {
    fun before()
    fun after(micros: Long?)
}

/** The full tool-calling chat format most services share. It never follows a redirect, so the key stays with its host. */
class OpenAiCompatibleProvider(
    private val model: BackupModel,
    private val key: String,
    private val meter: ModelMeter,
    client: OkHttpClient = OkHttpClient()
) : LLMProvider {
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(CONNECT_SECONDS, TimeUnit.SECONDS).readTimeout(READ_SECONDS, TimeUnit.SECONDS)
        .callTimeout(CALL_SECONDS, TimeUnit.SECONDS).build()

    override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
        withContext(Dispatchers.IO) {
            val body = body(model.model, messages, tools, toolChoice)
            try {
                send(body)
            } catch (e: OtherLimitName) {
                // Newer models of some services accept only the second name of the output limit.
                body.put("max_completion_tokens", body.remove("max_tokens"))
                send(body)
            }
        }

    private class OtherLimitName(message: String) : IOException(message)

    private suspend fun send(body: JSONObject): ModelTurn {
        meter.before()
        val request = Request.Builder().url(model.endpoint).header("Authorization", "Bearer $key")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        return http.awaitCancellable(request) { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw failure(response.code, raw, body.has("max_tokens"))
            val json = JSONObject(raw)
            meter.after(model.costMicros(json.optJSONObject("usage")))
            turn(json)
        }
    }

    companion object {
        private const val CONNECT_SECONDS = 10L
        private const val READ_SECONDS = 90L
        private const val CALL_SECONDS = 120L
        private const val MAX_TOKENS = 8192
        private const val ERROR_CHARS = 160
        private const val BAD_REQUEST = 400

        private fun failure(code: Int, raw: String, firstName: Boolean): IOException {
            val text = "Backup HTTP $code: " + raw.replace(Regex("\\s+"), " ").take(ERROR_CHARS)
            return if (code == BAD_REQUEST && firstName && "max_completion_tokens" in raw) OtherLimitName(text)
                else IOException(text)
        }

        /** Pure: the request. DeepSeek's private thinking text is dropped: other services reject the field. */
        internal fun body(model: String, messages: JSONArray, tools: JSONArray, toolChoice: String): JSONObject {
            val clean = JSONArray()
            for (i in 0 until messages.length()) {
                messages.optJSONObject(i)?.let { clean.put(JSONObject(it.toString()).apply { remove("reasoning_content") }) }
            }
            return JSONObject().put("model", model).put("messages", clean).put("max_tokens", MAX_TOKENS).apply {
                if (tools.length() > 0) put("tools", tools).put("tool_choice", toolChoice)
            }
        }

        /** Pure: the reply. A reply cut at the output limit never carries tool calls: they could be incomplete. */
        internal fun turn(json: JSONObject): ModelTurn {
            val choice = json.getJSONArray("choices").getJSONObject(0)
            val message = choice.getJSONObject("message")
            val finish = choice.optString("finish_reason").takeIf { it.isNotBlank() && it != "null" }
            val calls = message.optJSONArray("tool_calls").takeIf { finish != "length" } ?: JSONArray()
            return ModelTurn(if (message.isNull("content")) null else message.optString("content"),
                (0 until calls.length()).map { call(calls.getJSONObject(it), it) }, finishReason = finish)
        }

        private fun call(raw: JSONObject, index: Int): NativeToolCall {
            val function = raw.getJSONObject("function")
            return NativeToolCall(raw.optString("id").ifBlank { "backup_$index" }, function.getString("name"),
                function.opt("arguments")?.toString()?.ifBlank { null } ?: "{}")
        }
    }
}
