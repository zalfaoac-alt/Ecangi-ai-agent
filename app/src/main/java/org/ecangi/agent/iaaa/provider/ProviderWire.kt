package org.ecangi.agent.iaaa.provider

import android.content.Context
import androidx.annotation.VisibleForTesting
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import org.ecangi.agent.iaaa.ProviderFailure
import java.io.IOException
import java.net.ConnectException

/** The phone itself has no network: no provider failed, and the same request may be sent again once it is back. */
internal class PhoneOffline : ConnectException("The phone has no internet connection")

/** The request is larger than this model accepts. Nothing was sent, so another model may take it. */
internal class RequestTooLarge :
    ProviderFailure.Unavailable("Selected model context limit is too small for this request.")

/** The connection of one provider. [current] is asked again as each request leaves the phone. */
internal object ProviderWire {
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
