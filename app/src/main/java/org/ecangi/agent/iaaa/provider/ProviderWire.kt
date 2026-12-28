package org.ecangi.agent.iaaa.provider

import android.content.Context
import androidx.annotation.VisibleForTesting
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.RequestBody
import okio.BufferedSink
import org.ecangi.agent.iaaa.ProviderFailure
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException

/** The phone itself has no network: no provider failed, and the same request may be sent again once it is back. */
internal class PhoneOffline : ConnectException("The phone has no internet connection")

/** The request is larger than this model accepts. Nothing was sent, so another model may take it. */
internal class RequestTooLarge :
    ProviderFailure.Unavailable("Selected model context limit is too small for this request.")

/** The connection of one provider. [current] is asked again as each request leaves the phone. */
internal object ProviderWire {
    private const val MAX_REPLY_BYTES = 8L * 1024 * 1024
    private const val MAX_ERROR_BYTES = 64L * 1024

    /** Read no more than the same budget imposed on streamed model replies. Preserve declared encoding. */
    fun boundedText(response: Response, error: Boolean = false): String {
        val limit = if (error) MAX_ERROR_BYTES else MAX_REPLY_BYTES
        val body = response.body ?: return ""
        if (body.contentLength() > limit) throw ProviderFailure.Unavailable("Model reply exceeds the size limit")
        return response.peekBody(limit + 1).use { snapshot ->
            if (snapshot.contentLength() > limit) throw ProviderFailure.Unavailable("Model reply exceeds the size limit")
            snapshot.string()
        }
    }

    /** Tests only: leads every request to a server of their own. */
    @Volatile
    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    var detour: Interceptor? = null

    /** Tests only: whether the phone has a network. */
    @Volatile
    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    var network: Boolean? = null

    /** True when the connection was lost because the phone has no network, so the service did not fail. */
    fun offline(context: Context, failure: Throwable): Boolean {
        val lost = failure is ProviderNotDispatched || failure is IOException &&
            failure !is ProviderFailure.Unavailable && failure !is CompatibleHttpError
        return lost && !(network ?: BackupMind.online(context))
    }

    /** [free]: sending it again costs nothing. A paid request that may have arrived is not sent twice. */
    fun meaning(offline: Boolean, free: Boolean, failure: Throwable): Throwable =
        if (offline && (free || failure is ProviderNotDispatched)) PhoneOffline() else failure

    fun client(current: () -> Unit): OkHttpClient = builder(current).build()

    fun builder(current: () -> Unit): OkHttpClient.Builder = OkHttpClient.Builder()
        .apply { detour?.let(::addInterceptor) }
        .addNetworkInterceptor { chain -> current(); chain.proceed(chain.request()) }
}

internal fun singleDeepSeekChoice(raw: String): JSONObject {
    val json = JSONObject(raw)
    compatibleEnvelopeFailure(json)?.let { throw it }
    val choices = json.getJSONArray("choices")
    if (choices.length() != 1) throw IOException("Unexpected multiple or missing model choices")
    return choices.getJSONObject(0)
}

internal fun oneShotBody(payload: RequestBody, oneShot: Boolean): RequestBody {
    return if (!oneShot) payload else object : RequestBody() {
        override fun contentType() = payload.contentType()
        override fun contentLength() = payload.contentLength()
        override fun isOneShot() = true
        override fun writeTo(sink: BufferedSink) = payload.writeTo(sink)
    }
}
