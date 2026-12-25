package org.ecangi.agent.iaaa.provider

import android.content.Context
import okhttp3.Interceptor
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.ProviderFailure

/** Who answers the owner's chat. His decision of 25 December 2026: his paid primary first, then the free services. */
enum class ProviderMode {
    /** His paid primary; when it is out of order, out of balance or at its budget, a free service. */
    AUTO,
    /** Only his paid primary; no other service is asked. */
    PAID_ONLY,
    /** Only services with a verified zero price; no request goes to his paid primary, whichever part of Eagle asks. */
    FREE_ONLY,
    /** The setting of before this choice existed: free services first. Kept until he chooses. */
    FREE_FIRST;

    companion object {
        val choices = listOf(AUTO, PAID_ONLY, FREE_ONLY)

        /** Asked as each request to a paid model leaves, whatever part of Eagle sends it. */
        internal fun requirePaidAllowed(context: Context) {
            if (FreeProviderPolicy(context).mode == FREE_ONLY)
                throw ProviderFailure.Unavailable(context.getString(R.string.provider_mode_free_only_blocked))
        }

        internal fun paidGuard(context: Context) = Interceptor { chain ->
            requirePaidAllowed(context)
            chain.proceed(chain.request())
        }
    }
}

/** After an outage of his paid primary the next messages do not each wait for it again. */
internal class PrimaryRest(private val now: () -> Long = { System.nanoTime() / NANOS }) {
    @Volatile private var until = Long.MIN_VALUE
    val active: Boolean get() = now() < until
    fun begin() { until = now() + MILLIS }
    fun over() { until = Long.MIN_VALUE }

    companion object {
        private const val NANOS = 1_000_000L
        const val MILLIS = 5 * 60_000L
        /** One for the app: it is about the service, not about one conversation. */
        val shared = PrimaryRest()
    }
}
