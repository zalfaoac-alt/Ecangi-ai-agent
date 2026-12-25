package org.ecangi.agent.iaaa.provider

import androidx.annotation.VisibleForTesting
import okhttp3.Interceptor
import okhttp3.OkHttpClient

/** The connection of one provider. [current] is asked again as each request leaves the phone. */
internal object ProviderWire {
    /** Tests only: leads every request to a server of their own. */
    @Volatile
    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    var detour: Interceptor? = null

    fun client(current: () -> Unit): OkHttpClient = builder(current).build()

    fun builder(current: () -> Unit): OkHttpClient.Builder = OkHttpClient.Builder()
        .apply { detour?.let(::addInterceptor) }
        .addNetworkInterceptor { chain -> current(); chain.proceed(chain.request()) }
}
