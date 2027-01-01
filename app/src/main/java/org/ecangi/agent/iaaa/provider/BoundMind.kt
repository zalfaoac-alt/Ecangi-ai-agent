package org.ecangi.agent.iaaa.provider

import android.content.Context
import okhttp3.Interceptor
import okhttp3.Response
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.ProviderFailure

/**
 * The main mind as it was at one moment: the identity his approval is compared with and the connection that sends are
 * read together, so changing the main mind in between can never send approved content to a company he did not approve.
 */
internal class BoundMind private constructor(val id: String, val own: BackupMind?, private val current: () -> String) {
    class Changed : ProviderFailure.Unavailable("The main mind was changed; its approval no longer applies.")

    /** [id] while he keeps this mind, otherwise empty: no approval names an empty provider. */
    fun idIfCurrent(): String = if (current() == id) id else ""

    /** Checked on every connection attempt, after connecting and before anything is sent. */
    fun provider(context: Context): LLMProvider = guard().let {
        own?.provider(context, it) ?: ModelProviderFactory.deepSeek(context, it)
    }

    internal fun guard(): Interceptor = object : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            if (idIfCurrent().isEmpty()) throw Changed()
            return chain.proceed(chain.request())
        }
    }

    companion object {
        fun now(context: Context): BoundMind = of(BackupMind.main(context)) { ModelProviderFactory.primaryId(context) }

        internal fun of(own: BackupMind?, current: () -> String) =
            BoundMind(own?.id ?: ModelProviderFactory.PRIMARY_PROVIDER_ID, own, current)
    }
}
