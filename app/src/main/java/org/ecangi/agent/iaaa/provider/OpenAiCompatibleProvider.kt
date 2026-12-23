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
    suspend fun <T> admit(block: suspend () -> T): T = block()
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
    private val freeOnly: Boolean = false,
    private val strictDynamic: Boolean = false,
    private val catalogFree: Boolean = false,
    private val requireCurrent: () -> Unit = {}
) : LLMProvider {
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(CONNECT_SECONDS, TimeUnit.SECONDS).readTimeout(READ_SECONDS, TimeUnit.SECONDS)
        .callTimeout(CALL_SECONDS, TimeUnit.SECONDS)
        // Last network interceptor: after connection and existing authorization guards, just before the wire.
        .addNetworkInterceptor { chain ->
            chain.request().tag(DispatchAccounting::class.java)?.dispatched()
            chain.proceed(chain.request())
        }.build()

    override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
        withContext(Dispatchers.IO) {
            // A self-check may spend only through the meter it reserved, which counts DeepSeek alone.
            if (coroutineContext[SelfCheckBoundary.Key] != null)
                throw SpendMeter.BudgetReached(SpendMeter.BACKUP, "This provider is not metered for Self-Audit.")
            // Never treat an unchecked free-plan checkbox, local zero price, or another origin as a billing promise.
            // Enforce this even when the adapter is invoked directly, before admission, testing or any network request.
            if (freeOnly && !DynamicProviderRegistry.verifiedFree(model) && !(catalogFree && TrustedFreeContract.supports(model)))
                throw org.ecangi.agent.iaaa.ProviderFailure.Unavailable("Provider has no verified zero-price request contract.")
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
                    .put("request", 0).apply { if (freeOnly) put("image", 0) })
                .apply { if (freeOnly) put("zdr", true) })
            if (freeOnly) body.put("usage", JSONObject().put("include", true))
            if (catalogFree) body.put("plugins", JSONArray().apply {
                listOf("web", "file-parser", "fusion").forEach { put(JSONObject().put("id", it).put("enabled", false)) }
            })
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

    /** Per actual attempt, not per logical turn: an unresolved dispatched request costs an unknown amount. */
    private class DispatchAccounting(private val meter: ModelMeter) {
        private var sent = false
        private var finished = false
        private var settled = false
        @Synchronized fun dispatched() {
            if (finished && !sent) throw IOException("Backup request was cancelled before dispatch")
            sent = true
        }
        @Synchronized fun usage(micros: Long?) {
            if (!settled) { settled = true; meter.after(micros) }
        }
        // A definite, non-success HTTP rejection does not represent a completed inference.
        @Synchronized fun rejected() { settled = true }
        @Synchronized fun wasDispatched() = sent || settled
        @Synchronized fun finish() { finished = true; unknownIfNeeded() }
        private fun unknownIfNeeded() { if (sent && !settled) usage(null) }
    }

    /** Null only when the service asks for the other name of the output limit. */
    private suspend fun send(body: JSONObject): ModelTurn? = meter.admit { sendAdmitted(body) }

    private suspend fun sendAdmitted(body: JSONObject): ModelTurn? {
        // Admission can suspend until an earlier request settles; revalidate after waiting.
        currentCoroutineContext()[PromiseGmailRun]?.requireActive?.invoke()
        requireCurrent()
        meter.before()
        if (catalogFree && (!freeOnly || !TrustedFreeContract.supports(model) ||
                TrustedFreeContract.Evidence.verify(model, key, http, requireCurrent) == null))
            throw org.ecangi.agent.iaaa.ProviderFailure.Unavailable("Free provider key no longer has verified zero spend cap.")
        val accounting = DispatchAccounting(meter)
        val request = Request.Builder().url(model.endpoint).header("Authorization", "Bearer $key")
            .tag(DispatchAccounting::class.java, accounting)
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        try {
            return http.awaitCancellable(request) { response ->
                // Once a successful response arrives, even an unreadable body has unknown cost.
                if (response.isSuccessful) accounting.dispatched()
                else if (response.code in 300..399 || response.code in DEFINITE_REJECTIONS) accounting.rejected()
                if (response.isSuccessful && model.stream &&
                    response.header("Content-Type").orEmpty().startsWith("text/event-stream", ignoreCase = true)) {
                    val json = try { ProviderStream.read(checkNotNull(response.body).source()) }
                        catch (e: CompatibleRefusal) { throw e }
                        catch (e: CompatibleHttpError) { throw e }
                        catch (_: Exception) { throw IOException("Backup stream was not readable") }
                    settle(accounting, json.optJSONObject("usage"))
                    turn(json)
                } else {
                    val raw = response.body?.string().orEmpty()
                    if (response.isSuccessful) read(raw, accounting)
                    else {
                        val error = compatibleHttpFailure(response.code, raw)
                        if (error is CompatibleRefusal) throw error
                        // Only an unsupported output field gets the existing compatibility attempt.
                        if (response.code == BAD_REQUEST && body.has("max_tokens") && "max_completion_tokens" in raw) null
                        else if (freeOnly && error is CompatibleHttpError && error.definiteQuotaRejection) {
                            throw CompatibleHttpError(error.code, true,
                                FreeQuotaEvidence.directDaily(model.host, raw, response.header("x-ratelimit-remaining-requests")))
                        } else throw error
                    }
                }
            }
        } catch (e: IOException) {
            // Only a transport failure proven to precede wire dispatch is safe for dynamic handoff.
            if (strictDynamic && !accounting.wasDispatched() && e !is org.ecangi.agent.iaaa.ProviderFailure.Unavailable &&
                e !is CompatibleHttpError && e !is javax.net.ssl.SSLException) throw ProviderNotDispatched()
            throw e
        } finally {
            // Runs also when awaitCancellable cancels or fails before its response reader.
            accounting.finish()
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
            runCatching { it.movePointRight(6).setScale(0, java.math.RoundingMode.CEILING).longValueExact() }.getOrNull()
        }
        accounting.usage(micros)
        if (freeOnly && usd != null && usd.signum() > 0)
            throw org.ecangi.agent.iaaa.ProviderFailure.Unavailable("Free provider reported a charge; request stopped.")
    }

    /** A reply of the wrong shape is reported without its text or a parser message that quotes it. */
    private fun read(raw: String, accounting: DispatchAccounting): ModelTurn {
        val json = runCatching { JSONObject(raw) }.getOrNull()
        settle(accounting, json?.optJSONObject("usage"))
        return try { json?.let(::turn) ?: throw IOException("Backup reply was not readable") }
        catch (e: CompatibleRefusal) { throw e }
        catch (e: CompatibleHttpError) { throw e }
        catch (_: Exception) { throw IOException("Backup reply was not readable") }
    }

    companion object {
        private const val CONNECT_SECONDS = 10L
        private const val READ_SECONDS = 90L
        private const val CALL_SECONDS = 120L
        private const val MAX_TOKENS = 8192
        private const val BAD_REQUEST = 400
        private val DEFINITE_REJECTIONS = setOf(400, 401, 402, 403, 404, 405, 413, 415, 422, 429, 451)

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
            if (finish == "content_filter" || (!message.isNull("refusal") && message.optString("refusal").isNotBlank()))
                throw CompatibleRefusal()
            if (finish == "error") throw CompatibleHttpError(400)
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
