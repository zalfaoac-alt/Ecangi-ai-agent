package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.cognitive.DeepThinking
import org.ecangi.agent.iaaa.composio.PromiseGmailRun
import org.ecangi.agent.iaaa.governance.OutboundGuard
import org.ecangi.agent.iaaa.promises.PromiseMailRead
import org.ecangi.agent.iaaa.selfcheck.AuditPaidCalls
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import org.ecangi.agent.iaaa.spend.SpendBound
import org.ecangi.agent.iaaa.spend.SpendInterceptor
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.ecangi.agent.iaaa.stream.DeepSeekStreamRead
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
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
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS).build()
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

        /**
         * HTTP 400/404 naming the model (or the thinking switch, which only the new name receives) means
         * "this model setup is not accepted", so the next name is tried; any other error is reported as is.
         */
        internal fun isUnknownModel(code: Int, body: String): Boolean =
            (code == 400 || code == 404) &&
                (body.contains("model", ignoreCase = true) || body.contains("thinking", ignoreCase = true))
    }

    override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
        OutboundGuard.through(messages) { safe ->
            if (kotlin.coroutines.coroutineContext[PromiseMailRead.Key] == null) completeChat(safe, tools, toolChoice)
            else completePrivateExtraction(safe, tools, toolChoice)
        }

    private suspend fun completePrivateExtraction(
        messages: JSONArray, tools: JSONArray, toolChoice: String
    ): ModelTurn {
        require(models.isNotEmpty())
        // Private thread extraction is one attempt, not a chat turn with failover.
        val index = startIndex(preferred, fellBackAt, System.currentTimeMillis()).coerceIn(0, models.lastIndex)
        return completeWith(models[index], messages, tools, toolChoice)
    }

    private suspend fun completeChat(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
        require(models.isNotEmpty())
        // Deep thinking (the model asked for it this request): strongest model, thinking on. Any failure other than a
        // missing key falls back to the normal fast path, so depth never costs the owner his answer.
        val route = kotlin.coroutines.coroutineContext[DeepThinking]
        if (route?.deep == true) {
            completeDeep(route, messages, tools, toolChoice)?.let { return it }
            route.abandonDeep()
        }
        val start = startIndex(preferred, fellBackAt, System.currentTimeMillis()).coerceIn(0, models.lastIndex)
        if (route?.takeLastTry() == true) return lastTry(route, models[start], messages, tools, toolChoice)
        var lastError: IOException? = null
        for (index in start..models.lastIndex) {
            try {
                val turn = completeWith(models[index], route?.fastMessages(messages) ?: messages, tools, toolChoice)
                route?.completed(DeepThinking.FAST)
                if (index > 0 && index != preferred) fellBackAt = System.currentTimeMillis()
                preferred = index
                return turn
            } catch (e: UnknownModelException) {
                lastError = e
            }
        }
        throw lastError ?: IOException("DeepSeek model unavailable")
    }

    /** One request on the wire: no second model name, no repeat after a broken connection, no other service. */
    private suspend fun lastTry(route: DeepThinking, model: String, messages: JSONArray, tools: JSONArray,
                                toolChoice: String): ModelTurn = try {
        completeWith(model, route.fastMessages(messages), tools, toolChoice, Way.ONCE)
            .also { route.completed(DeepThinking.FAST) }
    } catch (e: ProviderFailure.Unavailable) { throw e
    } catch (e: DeepSeekKeyMissing) { throw e
    } catch (_: IOException) { throw ProviderFailure.LastTry() }

    /** Null when no deep answer came, or when it ran out of length again: then the fast route answers. */
    private suspend fun completeDeep(route: DeepThinking, messages: JSONArray, tools: JSONArray,
                                     toolChoice: String): ModelTurn? {
        for (model in DeepThinking.MODELS) {
            try {
                return completeWith(model, messages, tools, toolChoice, Way.DEEP).takeIf(route::accepts)
            }
            catch (e: DeepSeekKeyMissing) { route.abandonDeep(); throw e }
            catch (e: ProviderFailure.Unavailable) { route.abandonDeep(); throw e }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { }
        }
        return null
    }

    private class UnknownModelException(message: String) : IOException(message)

    /** FAST may be sent again after a broken connection, DEEP also thinks, and ONCE goes out a single time. */
    private enum class Way { FAST, DEEP, ONCE }

    private suspend fun completeWith(model: String, messages: JSONArray, tools: JSONArray,
                                     toolChoice: String, way: Way = Way.FAST): ModelTurn =
        withContext(Dispatchers.IO) {
            require(toolChoice in setOf("auto", "none", "required"))
            val key = apiKey().trim()
            if (key.isBlank()) throw DeepSeekKeyMissing()
            val body = JSONObject().put("model", model).put("messages", messages)
                .put("max_tokens", 8192)
            // Legacy names never think; the current name thinks by default, so it is switched off unless depth was
            // asked.
            if (way != Way.DEEP && model != "deepseek-chat") body.put("thinking", JSONObject().put("type", "disabled"))
            if (tools.length() > 0) {
                body.put("tools", tools)
                body.put("tool_choice", toolChoice)
            } else {
                require(toolChoice != "required") { "Cannot require tools when none are registered" }
            }
            if (way == Way.DEEP) org.ecangi.agent.iaaa.cognitive.DeepThinking.decorate(body)
            val audit = kotlin.coroutines.coroutineContext[SelfCheckBoundary.Key]
            val paid = audit?.let {
                if (client.interceptors.none { interceptor -> interceptor is SpendInterceptor })
                    throw SpendMeter.BudgetReached(SpendMeter.DEEPSEEK, "Audit cost meter is unavailable.")
                it.paid ?: throw SpendMeter.BudgetReached(SpendMeter.DEEPSEEK, "Audit mode does not authorize live calls.")
            }
            val live = DeepSeekStreamRead.streamFor(currentCoroutineContext())
            if (live != null) DeepSeekStreamRead.decorate(body)
            val payload = body.toString().toRequestBody("application/json".toMediaType())
            val promise = kotlin.coroutines.coroutineContext[PromiseGmailRun]
            val oneShot = way == Way.ONCE || paid != null || kotlin.coroutines.coroutineContext[PromiseMailRead.Key] != null
            val outbound = if (!oneShot) payload else object : RequestBody() {
                override fun contentType() = payload.contentType()
                override fun contentLength() = payload.contentLength()
                override fun isOneShot() = true
                override fun writeTo(sink: BufferedSink) = payload.writeTo(sink)
            }
            val traceTransport = kotlin.coroutines.coroutineContext[org.ecangi.agent.iaaa.selfcheck.TraceRuntime]
                ?.transport(SpendMeter.DEEPSEEK, model)
            val request = Request.Builder().url("https://api.deepseek.com/v1/chat/completions")
                .header("Authorization", "Bearer $key")
                .tag(AuditPaidCalls::class.java, paid)
                .tag(SpendBound::class.java, SpendBound.of(model, payload.contentLength(),
                    body.getLong("max_tokens")))
                .tag(org.ecangi.agent.iaaa.selfcheck.TraceRuntime.TransportEvidence::class.java, traceTransport)
                .post(outbound)
                .build()
            val transport = if (!oneShot) client else client.newBuilder().retryOnConnectionFailure(false)
                .followRedirects(false).followSslRedirects(false).apply {
                    if (promise != null) requirePromiseAuthority(promise)
                }.build()
            try {
                promise?.requireActive?.invoke()
                org.ecangi.agent.iaaa.modules.WorkLease.require()
                transport.awaitCancellable(request) { response ->
                    checkResponse(response, model)
                    live?.let { return@awaitCancellable DeepSeekStreamRead.read(response, it) }
                    if (response.body == null) throw IOException("Empty HTTP body")
                    val raw = org.ecangi.agent.iaaa.provider.ProviderWire.boundedText(response)
                    try { turnOf(raw) } catch (e: JSONException) { throw MalformedReply(e) }
                }.also { promise?.requireActive?.invoke() }
            } catch (e: MalformedReply) {
                // HTTP succeeded; a parsing failure has no failed transport event.
                promise?.requireActive?.invoke()
                throw e
            } catch (e: IOException) {
                promise?.requireActive?.invoke()
                traceTransport?.propagated(e)
                throw e
            }
        }

    private fun checkResponse(response: okhttp3.Response, model: String) {
        if (!response.isSuccessful) {
            // The error body never contains the key; a short excerpt makes failures understandable.
            val detail = runCatching { org.ecangi.agent.iaaa.provider.ProviderWire.boundedText(response, error = true) }.getOrDefault("")
                .replace(Regex("\\s+"), " ").take(160)
            throw when {
                org.ecangi.agent.iaaa.provider.ContextFit.saysTooLong(response.code, detail) ->
                    org.ecangi.agent.iaaa.provider.RequestTooLarge()
                isUnknownModel(response.code, detail) ->
                    UnknownModelException("DeepSeek HTTP ${response.code} (model $model): $detail")
                else -> IOException("DeepSeek HTTP ${response.code}" + if (detail.isBlank()) "" else ": $detail")
            }
        }
    }

    /** A complete HTTP answer that is not a usable reply (cut or garbled on the way): tried again like a lost one. */
    private class MalformedReply(cause: Throwable) : IOException("DeepSeek reply cannot be read", cause)

    private fun turnOf(raw: String): ModelTurn {
        val json = JSONObject(raw)
        org.ecangi.agent.iaaa.provider.compatibleEnvelopeFailure(json)?.let { throw it }
        val choices = json.getJSONArray("choices")
        if (choices.length() != 1) throw IOException("Unexpected multiple or missing model choices")
        val choice = choices.getJSONObject(0)
        val message = choice.getJSONObject("message")
        val finishReason = choice.optString("finish_reason").takeIf { it.isNotBlank() }
        org.ecangi.agent.iaaa.provider.badEnding(finishReason, message)?.let { throw it }
        // A truncated tool-call payload is not safe to execute.
        val calls = if (finishReason == "length") JSONArray()
            else message.optJSONArray("tool_calls") ?: JSONArray()
        val parsed = (0 until calls.length()).map { index ->
            val call = calls.getJSONObject(index)
            require(call.getString("type") == "function")
            val function = call.getJSONObject("function")
            NativeToolCall(call.getString("id"), function.getString("name"),
                function.getString("arguments"))
        }
        return ModelTurn(
            content = if (message.isNull("content")) null else message.optString("content", ""),
            toolCalls = parsed,
            reasoningContent = if (message.isNull("reasoning_content")) null
                else message.optString("reasoning_content", ""),
            finishReason = finishReason
        )
    }

    private fun OkHttpClient.Builder.requirePromiseAuthority(scope: PromiseGmailRun) {
        val checkAuthority = Interceptor { chain ->
            try {
                scope.requireActive()
            } catch (revoked: CancellationException) {
                // Across the OkHttp dispatcher, report an IOException without leaking a runtime exception.
                throw InterruptedIOException("Promise extraction revoked").apply { initCause(revoked) }
            }
            chain.proceed(chain.request())
        }
        interceptors().add(0, checkAuthority)
        addNetworkInterceptor(checkAuthority)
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
            } catch (e: OutOfMemoryError) {
                // Unanswered it would leave the request waiting for ever and stop the app; it is one failed reply.
                if (continuation.isActive) continuation.resumeWithException(IOException("The reply is too large for the memory", e))
            }
        }
    })
}
