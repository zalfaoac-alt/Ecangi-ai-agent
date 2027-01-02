package org.ecangi.agent.exam

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import okio.Buffer
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * The owner's limit for a paid exam, held before the money is spent and not counted afterwards. A request leaves only
 * when the most it can cost still fits beside everything already spent or on its way. What it really cost replaces that
 * amount when the service says so; a request whose fate nobody knows keeps its full amount and is never sent again.
 * Once one request did not fit nothing more is sent, so a question is never answered by half an Eagle.
 */
class PaidCap(private val limitMicros: Long, private val now: () -> Instant = Instant::now) {
    class Refused(why: String) : IOException("PAID_CAP $why")

    private val uncertain = mutableSetOf<String>()
    private var held = 0L
    private var lost = 0
    private var calls = 0
    @Volatile var closed = false; private set

    /** Everything that was spent or may have been. */
    val spentMicros: Long get() = synchronized(this) { held }

    fun json(): JSONObject = synchronized(this) { JSONObject().put("limitUsd", usd(limitMicros)).put("atMostUsd",
        usd(held))
        .put("requests", calls).put("uncertainRequests", lost).put("closed", closed) }

    /** One question's requests; [hurt] = it met the limit or an unknown outcome, so it says nothing about Eagle. */
    inner class Lane : Interceptor {
        @Volatile var hurt = false; private set

        override fun intercept(chain: Interceptor.Chain): Response {
            val sent = Buffer().also { chain.request().body?.writeTo(it) }.readUtf8()
            val print = MessageDigest.getInstance("SHA-256").digest(sent.toByteArray()).joinToString("") {
                "%02x".format(it) }
            val most = try { reserve(sent, print) } catch (e: Refused) { hurt = true; throw e }
            val response = try { chain.proceed(chain.request()) } catch (e: Exception) { unknown(print); throw e }
            val body = try { response.peekBody(MAX_BODY).string() } catch (e: Exception) { unknown(print)
                response.close(); throw e }
            when {
                response.code in REFUSED_BY_SERVICE -> settle(most, 0)
                else -> cost(body)?.takeIf { response.isSuccessful }?.let { settle(most, it) } ?: unknown(print)
            }
            return response
        }

        private fun unknown(print: String) { hurt = true; synchronized(this@PaidCap) { uncertain += print; lost++ } }

        /** The same waiting times as the app's own client; a broken connection is not sent a second time by itself. */
        fun client(meter: UsageMeter): OkHttpClient = OkHttpClient.Builder().addInterceptor(meter).addInterceptor(this)
            .retryOnConnectionFailure(false).followRedirects(false).connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS).callTimeout(120, TimeUnit.SECONDS).build()
    }

    private fun reserve(sent: String, print: String): Long = synchronized(this) {
        if (closed) throw Refused("closed")
        if (print in uncertain) throw Refused("the same request may already have been paid")
        val most = most(sent)
        if (most == null || held + most > limitMicros) { closed = true
            throw Refused(if (most == null) "cost without a bound" else "limit reached") }
        held += most; calls++
        most
    }

    /** An answer dearer than its request allowed means the bound is not one: it is counted and nothing more is sent. */
    private fun settle(most: Long, real: Long) = synchronized(this) { held += real - most
        if (real > most) closed = true }

    /** A text never has more tokens than bytes; the dearest hour and no discount are assumed. */
    private fun most(sent: String): Long? = runCatching {
        val body = JSONObject(sent)
        val rate = RATES[body.getString("model")] ?: return null
        val output = body.getLong("max_tokens").also { require(it > 0) }
        Math.ceil((sent.toByteArray().size + FRAME) * rate.first + output * rate.second).toLong()
    }.getOrNull()

    private fun cost(body: String): Long? = runCatching {
        val reply = JSONObject(body); val usage = reply.getJSONObject("usage")
        SpendMeter.costMicros(reply.getString("model"), now(), usage.getLong("prompt_tokens"),
            usage.optLong("prompt_cache_hit_tokens"), usage.getLong("completion_tokens"))
    }.getOrNull()

    companion object {
        /** DeepSeek's dearest hour, USD per million tokens = micro-dollars per token: unread prompt, answer. */
        private val RATES = mapOf("deepseek-flash" to (0.30 to 1.20), "deepseek-chat" to (0.30 to 1.20),
            "deepseek-v4-pro" to (1.32 to 3.96))
        /** Refused before any work: nothing is charged for these. */
        private val REFUSED_BY_SERVICE = setOf(400, 401, 402, 404, 422, 429)
        private const val FRAME = 4096
        private const val MAX_BODY = 32_000_000L
        private fun usd(micros: Long) = micros / 1_000_000.0
    }
}
