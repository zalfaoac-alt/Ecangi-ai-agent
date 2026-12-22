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
import org.ecangi.agent.iaaa.cognitive.DeepThinking
import org.ecangi.agent.iaaa.composio.PromiseGmailRun
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Counts one provider's cost: [before] throws when the owner's budget is reached, [after] records a reply. */
interface ModelMeter {
    fun before()
    fun after(micros: Long?)
}

/**
 * The full tool-calling chat format most services share. It never follows a redirect, so the key stays with its host,
 * and the connection layer never sends a request twice on its own.
 */
class OpenAiCompatibleProvider(
    private val model: BackupModel,
    private val key: String,
    private val meter: ModelMeter,
    client: OkHttpClient = OkHttpClient(),
    private val requireCurrent: () -> Unit = {}
) : LLMProvider {
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(CONNECT_SECONDS, TimeUnit.SECONDS).readTimeout(READ_SECONDS, TimeUnit.SECONDS)
        .callTimeout(CALL_SECONDS, TimeUnit.SECONDS).build()

    override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
        withContext(Dispatchers.IO) {
            // A self-check may spend only through the meter it reserved, which counts DeepSeek alone.
            if (coroutineContext[SelfCheckBoundary.Key] != null)
                throw SpendMeter.BudgetReached(SpendMeter.BACKUP, "This provider is not metered for Self-Audit.")
            val body = body(model.model, messages, tools, toolChoice)
            model.contextLimit?.let { limit ->
                // Conservative transport estimate; do not silently drop memory or history.
                val room = limit - body.toString().toByteArray(Charsets.UTF_8).size
                if (room < 1) throw org.ecangi.agent.iaaa.ProviderFailure.Unavailable("Selected model context limit is too small for this request.")
                body.put("max_tokens", minOf(MAX_TOKENS, room))
            }
            if (model.isOpenRouter) body.put("provider", JSONObject()
                .put("allow_fallbacks", false).put("data_collection", "deny").put("require_parameters", true)
                .put("max_price", JSONObject().put("prompt", model.prices.input).put("completion", model.prices.output)
                    .put("request", 0)))
            if (model.stream) body.put("stream", true).put("stream_options", JSONObject().put("include_usage", true))
            val active = coroutineContext[PromiseGmailRun]?.requireActive ?: {}
            active()
            requireCurrent()
            val first = send(body)
            // Newer models of some services accept only the second name of the output limit.
            val turn = first ?: send(body.put("max_completion_tokens", body.remove("max_tokens")))
            active()
            requireCurrent()
            coroutineContext[DeepThinking]?.completed(DeepThinking.FAST)
            checkNotNull(turn)
        }

    /** Null only when the service asks for the other name of the output limit. */
    private suspend fun send(body: JSONObject): ModelTurn? {
        requireCurrent()
        meter.before()
        val request = Request.Builder().url(model.endpoint).header("Authorization", "Bearer $key")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        return http.awaitCancellable(request) { response ->
            if (response.isSuccessful && model.stream &&
                response.header("Content-Type").orEmpty().startsWith("text/event-stream", ignoreCase = true)) {
                val json = try { ProviderStream.read(checkNotNull(response.body).source()) }
                    catch (e: CompatibleRefusal) { meter.after(null); throw e }
                    catch (e: CompatibleHttpError) { meter.after(null); throw e }
                    catch (_: Exception) { meter.after(null); throw IOException("Backup stream was not readable") }
                meter.after(model.costMicros(json.optJSONObject("usage")))
                turn(json)
            } else {
                val raw = response.body?.string().orEmpty()
                if (response.isSuccessful) read(raw)
                else {
                    val error = compatibleHttpFailure(response.code, raw)
                    if (error is CompatibleRefusal) throw error
                    // Only an unsupported output field gets the existing compatibility attempt.
                    if (response.code == BAD_REQUEST && body.has("max_tokens") && "max_completion_tokens" in raw) null
                    else throw error
                }
            }
        }
    }

    /** A reply of the wrong shape is reported without its text or a parser message that quotes it. */
    private fun read(raw: String): ModelTurn {
        val json = runCatching { JSONObject(raw) }.getOrNull()
        meter.after(model.costMicros(json?.optJSONObject("usage")))
        return try { json?.let(::turn) ?: throw IOException("Backup reply was not readable") }
        catch (e: CompatibleRefusal) { throw e }
        catch (_: Exception) { throw IOException("Backup reply was not readable") }
    }

    companion object {
        private const val CONNECT_SECONDS = 10L
        private const val READ_SECONDS = 90L
        private const val CALL_SECONDS = 120L
        private const val MAX_TOKENS = 8192
        private const val BAD_REQUEST = 400

        /** Pure: the request. DeepSeek's private thinking text is dropped: other services reject the field. */
        internal fun body(model: String, messages: JSONArray, tools: JSONArray, toolChoice: String): JSONObject {
            val clean = JSONArray()
            for (i in 0 until messages.length()) {
                val message = messages.optJSONObject(i) ?: continue
                clean.put(JSONObject(message.toString()).apply { remove("reasoning_content") })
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
            if (finish == "content_filter" || (!message.isNull("refusal") && message.optString("refusal").isNotBlank()))
                throw CompatibleRefusal()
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
