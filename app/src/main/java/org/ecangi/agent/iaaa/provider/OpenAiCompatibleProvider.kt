package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.awaitCancellable
import org.ecangi.agent.iaaa.cognitive.DeepThinking
import org.ecangi.agent.iaaa.composio.PromiseGmailRun
import org.ecangi.agent.iaaa.governance.OutboundGuard
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.ecangi.agent.iaaa.stream.DeepSeekStreamRead
import org.ecangi.agent.iaaa.stream.ReplyStream
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

private const val MICRODOLLAR_SCALE = 6
private const val REDIRECT_FIRST = 300
private const val REDIRECT_LAST = 399

/**
 * The full tool-calling chat format most services share. It never follows a redirect, so the key stays with its host,
 * and the connection layer never sends a request twice on its own.
 */
class OpenAiCompatibleProvider(
    private val model: BackupModel,
    private val key: String,
    private val meter: ModelMeter,
    client: OkHttpClient = ProviderWire.client {},
    private val billing: BillingGuard = BillingGuard(),
    private val requireCurrent: () -> Unit = {}
) : LLMProvider {
    data class BillingGuard(val freeOnly: Boolean = false, val strictDynamic: Boolean = false, val catalogFree: Boolean = false)
    private val freeOnly get() = billing.freeOnly
    private val strictDynamic get() = billing.strictDynamic
    private val catalogFree get() = billing.catalogFree

    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .eventListenerFactory(org.ecangi.agent.iaaa.diag.ServiceWatchDeadline.factory(client.eventListenerFactory))
        .addInterceptor(org.ecangi.agent.iaaa.diag.ServiceWatch.model(model.name))
        .connectTimeout(CONNECT_SECONDS, TimeUnit.SECONDS).readTimeout(READ_SECONDS, TimeUnit.SECONDS)
        .callTimeout(CALL_SECONDS, TimeUnit.SECONDS)
        // Last network interceptor: after connection and existing authorization guards, just before the wire.
        .addNetworkInterceptor { chain ->
            chain.request().tag(DispatchAccounting::class.java)?.dispatched()
            chain.proceed(chain.request())
        }.build()

    override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
        OutboundGuard.through(messages) { answer(it, tools, toolChoice) }

    private suspend fun answer(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
        withContext(Dispatchers.IO) {
            // A self-check may spend only through the meter it reserved, which counts DeepSeek alone.
            if (coroutineContext[SelfCheckBoundary.Key] != null)
                throw SpendMeter.BudgetReached(SpendMeter.BACKUP, "This provider is not metered for Self-Audit.")
            val body = SentPictures.into(guardedBody(messages, tools, toolChoice), model)
            val active = coroutineContext[PromiseGmailRun]?.requireActive ?: {}
            active()
            requireCurrent()
            val first = SentPictures.orWithout(body) { send(it) }
            // Newer models of some services accept only the second name of the output limit.
            val turn = first ?: send(body.put("max_completion_tokens", body.remove("max_tokens")))
            active()
            requireCurrent()
            coroutineContext[DeepThinking]?.completed(DeepThinking.FAST)
            ProviderTurn.distinct(WrittenCalls.read(checkNotNull(turn), tools), messages)
        }

    private fun catalogContract() = catalogFree && TrustedFreeContract.supports(model)
    private fun verifiedFreeContract() = DynamicProviderRegistry.verifiedFree(model) || catalogContract()

    private fun guardedBody(messages: JSONArray, tools: JSONArray, toolChoice: String): JSONObject {
        // Never treat an unchecked free-plan checkbox, local zero price, or another origin as a billing promise.
        // Enforce this even when the adapter is invoked directly, before admission, testing or any network request.
        if (freeOnly && !verifiedFreeContract())
            throw ProviderFailure.Unavailable("Provider has no verified zero-price request contract.")
        val body = body(model.model, messages, tools, toolChoice)
        model.contextLimit?.let { limit ->
            // A careful estimate; memory and history are never dropped in silence.
            val room = limit - ProviderTurn.tokens(body)
            if (room < 1) throw RequestTooLarge()
            body.put("max_tokens", minOf(MAX_TOKENS, room))
        }
        applyTransportOptions(body)
        return body
    }

    private fun applyTransportOptions(body: JSONObject) {
        if (model.isOpenRouter) body.put("provider", JSONObject()
            .put("allow_fallbacks", false).put("data_collection", "deny").put("require_parameters", true)
            .put("max_price", JSONObject().put("prompt", model.prices.input).put("completion", model.prices.output)
                .put("request", 0).apply { if (freeOnly) put("image", 0) })
            .apply { if (freeOnly) put("zdr", true) })
        if (freeOnly) body.put("usage", JSONObject().put("include", true))
        if (catalogFree) body.put("plugins", JSONArray().apply {
            listOf("web", "file-parser", "fusion").forEach { put(JSONObject().put("id", it).put("enabled", false)) }
        })
        if (model.stream) body.put("stream", true).put("stream_options", JSONObject().put("include_usage", true))
    }

    /** Per actual attempt, not per logical turn: an unresolved dispatched request costs an unknown amount. */
    private class DispatchAccounting(private val attempt: ModelMeter.Attempt, val live: ReplyStream? = null) {
        private var sent = false
        private var finished = false
        private var settled = false
        @Synchronized fun dispatched() {
            if (finished && !sent) throw IOException("Backup request was cancelled before dispatch")
            sent = true
        }
        @Synchronized fun usage(micros: Long?) {
            if (!settled) { settled = true; attempt.settle(micros) }
        }
        // A definite, non-success HTTP rejection does not represent a completed inference.
        @Synchronized fun rejected() { if (!settled) { settled = true; attempt.release() } }
        @Synchronized fun wasDispatched() = sent || settled
        @Synchronized fun finish() {
            finished = true
            if (!settled) {
                if (sent) usage(null) else rejected()
            }
        }
    }

    /** Null only when the service asks for the other name of the output limit. */
    private suspend fun send(body: JSONObject): ModelTurn? = meter.admit { sendAdmitted(body) }

    private suspend fun sendAdmitted(body: JSONObject): ModelTurn? {
        // Admission can suspend until an earlier request settles; revalidate after waiting.
        currentCoroutineContext()[PromiseGmailRun]?.requireActive?.invoke()
        requireCurrent()
        meter.before()
        val live = DeepSeekStreamRead.streamFor(currentCoroutineContext())
        // Persist this exact request's maximum charge before the wire; every exit settles or releases its own ticket.
        val accounting = DispatchAccounting(meter.beginAttempt(model.mostMicros(body)), live)
        try {
            ensureCatalogProof()
            org.ecangi.agent.iaaa.modules.WorkLease.require()
            val request = Request.Builder().url(model.endpoint).header("Authorization", "Bearer $key")
                .tag(DispatchAccounting::class.java, accounting)
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()
            return http.awaitCancellable(request) { response -> decoder.handleResponse(response, body, accounting) }
        } catch (e: IOException) {
            // Only a transport failure proven to precede wire dispatch is safe for dynamic handoff.
            throw transportFailure(e, accounting)
        } finally {
            // Runs also when awaitCancellable cancels or fails before its response reader.
            accounting.finish()
        }
    }

    private suspend fun ensureCatalogProof() {
        if (!catalogFree) return
        val enabledContract = freeOnly && TrustedFreeContract.supports(model)
        if (!enabledContract || TrustedFreeContract.Evidence.verify(model, key, http, requireCurrent) == null)
            throw ProviderNotDispatched("Free provider key no longer has verified zero spend cap.")
    }

    private fun transportFailure(error: IOException, accounting: DispatchAccounting): IOException = when (error) {
        is ProviderFailure.Unavailable, is CompatibleHttpError,
        is javax.net.ssl.SSLException -> error
        else -> if (strictDynamic && !accounting.wasDispatched()) ProviderNotDispatched() else error
    }

    private val decoder = ResponseDecoder()
    private inner class ResponseDecoder {
        fun handleResponse(response: okhttp3.Response, body: JSONObject, accounting: DispatchAccounting): ModelTurn? {
            // Successful but unreadable bodies have unknown cost.
            if (response.isSuccessful) accounting.dispatched()
            else if (response.code in REDIRECT_FIRST..REDIRECT_LAST ||
                response.code in CompatibleHttpError.DEFINITE_REJECTIONS)
                accounting.rejected()
            val streaming = response.isSuccessful && model.stream &&
                response.header("Content-Type").orEmpty().startsWith("text/event-stream", ignoreCase = true)
            if (streaming) {
                val json = streamReply(response, accounting.live)
                settle(accounting, json.optJSONObject("usage"))
                return turn(json)
            }
            val raw = if (response.isSuccessful) ProviderWire.boundedText(response)
                else runCatching { ProviderWire.boundedText(response, error = true) }.getOrDefault("")
            return if (response.isSuccessful) read(raw, accounting) else handleError(response, raw, body)
        }

        /** STR-01: his answer reaches the screen while the service writes it, as with the first provider. */
        private fun streamReply(response: okhttp3.Response, live: ReplyStream?): JSONObject {
            live?.reset()
            val json = readSafely("Backup stream was not readable") {
                try {
                    ProviderStream.read(checkNotNull(response.body).source()) { live?.offer(it) }
                } catch (refused: CompatibleRefusal) {
                    live?.withdraw()
                    throw refused
                }
            }
            val message = json.getJSONArray("choices").getJSONObject(0).getJSONObject("message")
            if (message.has("tool_calls")) live?.withdraw() else live?.flush(message.optString("content"))
            return json
        }

        private fun <T> readSafely(message: String, block: () -> T): T =
            runCatching(block).getOrElse { failure ->
                throw when (failure) {
                    is CompatibleRefusal, is CompatibleHttpError -> failure
                    is Exception -> IOException(message)
                    else -> failure
                }
            }

        private fun handleError(response: okhttp3.Response, raw: String, body: JSONObject): ModelTurn? {
            val error = compatibleHttpFailure(response.code, raw)
            if (error is CompatibleRefusal) throw error
            // Only an unsupported output field gets the existing compatibility attempt.
            if (response.code == BAD_REQUEST && body.has("max_tokens") && "max_completion_tokens" in raw) return null
            throw when {
                ContextFit.saysTooLong(response.code, raw) -> RequestTooLarge()
                freeOnly && error is CompatibleHttpError && error.definiteQuotaRejection ->
                    CompatibleHttpError(error.code, true, FreeQuotaEvidence.directDaily(model.host, raw,
                        response.header("x-ratelimit-remaining-requests")))
                else -> error
            }
        }

        /** Free cost is reported by the provider, never inferred from the locally entered zero tariff. */
        private fun settle(accounting: DispatchAccounting, usage: JSONObject?) {
            if (!freeOnly && !strictDynamic) {
                accounting.usage(model.costMicros(usage))
                return
            }
            val usd = (usage?.opt("cost") as? Number)?.toString()?.toBigDecimalOrNull()
                ?.takeIf { it.signum() >= 0 }
            val micros = usd?.let {
                runCatching { it.movePointRight(MICRODOLLAR_SCALE).setScale(0, java.math.RoundingMode.CEILING)
                    .longValueExact() }.getOrNull()
            }
            accounting.usage(micros)
            if (freeOnly && usd != null && usd.signum() > 0)
                throw ProviderFailure.Unavailable("Free provider reported a charge; request stopped.")
        }

        /** A reply of the wrong shape is reported without its text or a parser message that quotes it. */
        private fun read(raw: String, accounting: DispatchAccounting): ModelTurn {
            val json = runCatching { JSONObject(raw) }.getOrNull()
            settle(accounting, json?.optJSONObject("usage"))
            return readSafely("Backup reply was not readable") {
                json?.let(::turn) ?: throw IOException("Backup reply was not readable")
            }
        }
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
            compatibleEnvelopeFailure(json)?.let { throw it }
            val choice = json.getJSONArray("choices").getJSONObject(0)
            val message = choice.getJSONObject("message")
            val finish = choice.optString("finish_reason").takeIf { it.isNotBlank() && it != "null" }
            badEnding(finish, message)?.let { throw it }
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
