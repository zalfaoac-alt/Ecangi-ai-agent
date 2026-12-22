package org.ecangi.agent.iaaa.radar

import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.Instant
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.ecangi.agent.iaaa.screen.ScreenPolicy

/** Fixed HTTPS endpoint; redirects and automatic retries are forbidden. Never log identifier or response. */
internal class RadarTransport {
    private val activeCall = AtomicReference<Call?>()
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS).build()

    fun cancel() { activeCall.getAndSet(null)?.cancel() }

    fun acquire(config: RadarConfig, now: Instant, authorized: () -> Boolean): AcquisitionResult {
        return acquirePages(authorized) { offset -> acquirePage(config, now, offset, authorized) }
    }

    /** The production loop and deterministic test transport share the same pagination contract. */
    internal fun acquirePages(authorized: () -> Boolean, pageAt: (Int) -> AcquisitionResult): AcquisitionResult {
        val notices = mutableListOf<Pair<OpportunityNotice, SourceEvidence>>()
        var offset = 0
        var failure: SourceFailure? = null
        var filtered = 0
        repeat(MAX_PAGES) {
            if (!authorized()) return AcquisitionResult.Unavailable(SourceFailure.NOT_AUTHORIZED)
            val result = try {
                pageAt(offset)
            } catch (cancelled: java.util.concurrent.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                AcquisitionResult.Unavailable(SourceFailure.ACCESS_FAILED)
            }
            if (!authorized()) return AcquisitionResult.Unavailable(SourceFailure.NOT_AUTHORIZED)
            when (result) {
                is AcquisitionResult.Unavailable -> return if (notices.isEmpty()) result
                    else AcquisitionResult.Found(notices, true, offset, result.cause, filtered)
                is AcquisitionResult.Found -> {
                    notices += result.notices
                    filtered += result.filteredRows
                    failure = failure ?: result.failure
                    val next = result.nextOffset
                    if (next == null) return AcquisitionResult.Found(notices,
                        failure != null || result.moreAvailable, failure = failure, filteredRows = filtered)
                    if (next <= offset) return AcquisitionResult.Found(notices, true, offset,
                        SourceFailure.ACCESS_FAILED, filtered)
                    offset = next
                }
            }
        }
        return AcquisitionResult.Found(notices, true, offset, failure, filtered)
    }

    private fun acquirePage(config: RadarConfig, now: Instant, offset: Int, authorized: () -> Boolean): AcquisitionResult {
        val call = request(config, offset)?.let(client::newCall) ?: return AcquisitionResult.Unavailable(SourceFailure.NOT_AUTHORIZED)
        val accepted = synchronized(ScreenPolicy) {
            authorized() && activeCall.compareAndSet(null, call)
        }
        return if (accepted) {
            try { read(call, now, offset) }
            finally { activeCall.compareAndSet(call, null); call.cancel() }
        } else {
            call.cancel()
            AcquisitionResult.Unavailable(SourceFailure.NOT_AUTHORIZED)
        }
    }

    fun call(config: RadarConfig): Call? = request(config)?.let(client::newCall)

    internal fun request(config: RadarConfig, offset: Int = 0): Request? {
        val query = ReliefWebAdapter.request(config, offset) ?: return null
        val url = query.endpoint.toHttpUrl().newBuilder().addQueryParameter("appname", config.appName).build()
        return Request.Builder().url(url)
            .post(query.body.toRequestBody("application/json".toMediaType())).build()
    }

    fun read(call: Call, now: Instant, offset: Int = 0): AcquisitionResult = call.execute().use { response ->
        if (!response.isSuccessful) return AcquisitionResult.Unavailable(SourceFailure.ACCESS_FAILED)
        val source = response.body?.source() ?: return AcquisitionResult.Unavailable(SourceFailure.ACCESS_FAILED)
        if (source.request(MAX_BYTES + 1)) return AcquisitionResult.Unavailable(SourceFailure.ACCESS_FAILED)
        ReliefWebAdapter.parse(source.readUtf8(), now, offset)
    }

    private companion object {
        const val MAX_BYTES = 2L * 1024 * 1024
        const val TIMEOUT_SECONDS = 25L
        const val MAX_PAGES = 10
    }
}
