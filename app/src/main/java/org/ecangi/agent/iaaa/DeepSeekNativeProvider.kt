package org.ecangi.agent.iaaa

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.ecangi.agent.iaaa.ProviderErrors.Kind
import org.ecangi.agent.iaaa.ProviderErrors.Vendor
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import java.util.concurrent.TimeUnit

/**
 * Native tool-calling adapter. No legacy JSON final/tool envelope and no SmartRouter.
 * DeepSeek announced the retirement of "deepseek-chat" (api-docs.deepseek.com/updates, 2026-04-24), so the
 * current name is tried first with thinking disabled (same behaviour and price as before); if DeepSeek
 * says that model does not exist, the next name is tried once and remembered for later calls.
 */
class DeepSeekNativeProvider(
    private val apiKey: () -> String,
    private val models: List<String> = DEFAULT_MODELS,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS).build(),
    /** Set for the request planner (0.0): the same message should get the same plan every time. */
    private val temperature: Double? = null
) : LLMProvider {
    companion object {
        val DEFAULT_MODELS = listOf("deepseek-flash", "deepseek-chat")
        /** Index into the model list that last worked; shared by chat and background work. */
        @Volatile internal var preferred = 0
        /** When the main model last failed over to a fallback. */
        @Volatile internal var fellBackAt = 0L
        const val RETRY_MAIN_MILLIS = 30 * 60_000L

        /** Audit P8-001: a fallback is temporary — after [RETRY_MAIN_MILLIS] the main model is tried first again. */
        internal fun startIndex(preferred: Int, fellBackAt: Long, now: Long): Int =
            if (preferred > 0 && now - fellBackAt >= RETRY_MAIN_MILLIS) 0 else preferred

        private val modelMissing = Regex("(?i)\\b(?:model(?: [^\\r\\n]{0,40})? (?:not found|not exist|does not exist)|unknown model)\\b")
        private val thinkingUnsupported = Regex("""(?i)\b(?:unknown|unsupported) (?:parameter|field)[: ]+["'\s]*thinking\b""")

        /** Only an explicit unknown model/setup error permits trying the alternate model at the same endpoint. */
        internal fun isUnknownModel(code: Int, body: String): Boolean {
            if (code != 400 && code != 404) return false
            val error = runCatching { JSONObject(body).optJSONObject("error") }.getOrNull()
            val type = error?.optString("code")
            val description = error?.optString("message")?.takeIf { it.isNotBlank() } ?: body
            return type in setOf("model_not_found", "model_not_exist") ||
                modelMissing.containsMatchIn(description) || thinkingUnsupported.containsMatchIn(description)
        }
    }

    override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
        require(models.isNotEmpty())
        val start = startIndex(preferred, fellBackAt, System.currentTimeMillis()).coerceIn(0, models.lastIndex)
        var lastError: UnknownModelException? = null
        for (index in start..models.lastIndex) {
            try {
                val turn = completeWith(models[index], messages, tools, toolChoice)
                if (index > 0 && index != preferred) fellBackAt = System.currentTimeMillis()
                preferred = index
                return turn
            } catch (e: UnknownModelException) {
                lastError = e
            }
        }
        throw ProviderErrors.Http(Vendor.DEEPSEEK, lastError?.status ?: 404, Kind.MODEL_UNAVAILABLE)
    }

    private class UnknownModelException(val status: Int) : IOException()

    private suspend fun completeWith(model: String, messages: JSONArray, tools: JSONArray,
                                     toolChoice: String): ModelTurn =
        withContext(Dispatchers.IO) {
            require(toolChoice in setOf("auto", "none", "required"))
            val key = apiKey().trim()
            if (key.isBlank()) throw DeepSeekKeyMissing()
            val body = JSONObject().put("model", model).put("messages", messages)
                .put("max_tokens", 8192)
            temperature?.let { body.put("temperature", it) }
            // Legacy names never think; the current name thinks by default, so it is switched off.
            if (model != "deepseek-chat") body.put("thinking", JSONObject().put("type", "disabled"))
            if (tools.length() > 0) {
                body.put("tools", tools)
                body.put("tool_choice", toolChoice)
            } else {
                require(toolChoice != "required") { "Cannot require tools when none are registered" }
            }
            val request = Request.Builder().url("https://api.deepseek.com/v1/chat/completions")
                .header("Authorization", "Bearer $key")
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .build()
            client.awaitCancellable(request) { response ->
                if (!response.isSuccessful) {
                    if (response.code in setOf(400, 404) && isUnknownModel(response.code, response.peekBody(4096).string()))
                        throw UnknownModelException(response.code)
                    throw ProviderErrors.Http(Vendor.DEEPSEEK, response.code)
                }
                val raw = response.body?.string()?.takeIf { it.isNotBlank() }
                    ?: throw ProviderErrors.InvalidResponse(Vendor.DEEPSEEK, Kind.EMPTY_RESPONSE)
                parseTurn(raw, toolChoice)
            }
        }

    private fun parseTurn(raw: String, toolChoice: String): ModelTurn = try {
        val choice = JSONObject(raw).getJSONArray("choices").getJSONObject(0)
        val reason = choice.getString("finish_reason")
        when (reason) {
            "length" -> ModelTurn(null, finishReason = reason) // never publish or execute even parseable partial output
            "content_filter" -> throw ProviderErrors.InvalidResponse(Vendor.DEEPSEEK, Kind.BLOCKED)
            "insufficient_system_resource" -> throw ProviderErrors.InvalidResponse(Vendor.DEEPSEEK, Kind.SERVER)
            "stop", "tool_calls" -> {
                val message = choice.getJSONObject("message")
                val calls = message.optJSONArray("tool_calls") ?: JSONArray()
                require((reason == "tool_calls" && calls.length() > 0 && toolChoice != "none") ||
                    (reason == "stop" && calls.length() == 0))
                val parsed = (0 until calls.length()).map { index ->
                    val call = calls.getJSONObject(index)
                    require(call.getString("type") == "function")
                    val function = call.getJSONObject("function")
                    NativeToolCall(call.getString("id"), function.getString("name"), function.getString("arguments"))
                }
                val content = message.opt("content") as? String
                if (reason == "stop" && content.isNullOrBlank())
                    throw ProviderErrors.InvalidResponse(Vendor.DEEPSEEK, Kind.EMPTY_RESPONSE)
                ModelTurn(content, parsed, message.opt("reasoning_content") as? String, reason)
            }
            else -> throw ProviderErrors.InvalidResponse(Vendor.DEEPSEEK, Kind.PROTOCOL)
        }
    } catch (_: JSONException) {
        throw ProviderErrors.InvalidResponse(Vendor.DEEPSEEK, Kind.PROTOCOL)
    } catch (_: IllegalArgumentException) {
        throw ProviderErrors.InvalidResponse(Vendor.DEEPSEEK, Kind.PROTOCOL)
    }
}

/**
 * Keep the continuation pending until the complete body has been consumed.
 * This ensures a cancelled coroutine cancels the active OkHttp Call, even while
 * response.body.string() or a bounded InputStream read is still in progress.
 */
internal suspend fun <T> OkHttpClient.awaitCancellable(
    request: Request,
    read: (Response) -> T
): T = suspendCancellableCoroutine { continuation ->
    val call = newCall(request)
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            if (!continuation.isActive) {
                response.close()
                return
            }
            try {
                val value = response.use(read)
                if (continuation.isActive) continuation.resume(value)
            } catch (e: Exception) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }
        }
    })
}
