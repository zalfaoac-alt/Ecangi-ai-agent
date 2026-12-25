package org.ecangi.agent.iaaa

import android.content.Context
import androidx.annotation.VisibleForTesting
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.provider.BackupMind
import org.ecangi.agent.iaaa.provider.BackupRoute

/** Production always uses the approved DeepSeek adapter and public-page reader. */
object ModelProviderFactory {
    @Volatile
    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    var modelOverride: ((Context) -> LLMProvider)? = null

    @Volatile
    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    var readWebToolOverride: ((SourceLedger) -> NativeTool)? = null

    @Volatile private var metered: okhttp3.OkHttpClient? = null

    /** The production client with the usage ledger added (same timeouts as DeepSeekNativeProvider's default). */
    @Synchronized private fun client(context: Context): okhttp3.OkHttpClient = metered ?: okhttp3.OkHttpClient.Builder()
        .addInterceptor(UsageLedger(java.io.File(context.applicationContext.filesDir, "usage.json")))
        .addInterceptor(spendInterceptor(context.applicationContext))
        .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS).readTimeout(90, java.util.concurrent.TimeUnit.SECONDS)
        .callTimeout(120, java.util.concurrent.TimeUnit.SECONDS).build().also { metered = it }

    private fun spendInterceptor(app: Context): org.ecangi.agent.iaaa.spend.SpendInterceptor {
        val store = org.ecangi.agent.iaaa.spend.SpendMeter.Store(app)
        return org.ecangi.agent.iaaa.spend.SpendInterceptor({ store.status(org.ecangi.agent.iaaa.spend.SpendMeter.DEEPSEEK) },
            { at, micros -> store.record(org.ecangi.agent.iaaa.spend.SpendMeter.DEEPSEEK, at, micros) },
            { s -> org.ecangi.agent.cleanv2.AppLanguage.localized(app).getString(
                org.ecangi.agent.R.string.spend_budget_reached, "DeepSeek",
                org.ecangi.agent.iaaa.spend.SpendMeter.usd(s.month), org.ecangi.agent.iaaa.spend.SpendMeter.usd(s.budget ?: 0)) })
    }

    internal const val PRIMARY_PROVIDER_ID = "deepseek"

    /** The identity of the owner's main mind now. Features that asked his consent bind it to this identity, so choosing
     * another main mind (or changing its address, name or key) makes them ask again before any content goes there. */
    internal fun primaryId(context: Context): String = BackupMind.main(context)?.id ?: PRIMARY_PROVIDER_ID

    /** The main mind alone, without the chat fallback: the one he chose, otherwise DeepSeek. */
    internal fun primary(context: Context, wireGuard: okhttp3.Interceptor? = null,
                         responseGuard: okhttp3.Interceptor? = null): LLMProvider =
        BackupMind.main(context)?.provider(context, wireGuard, responseGuard)
            ?: deepSeek(context, wireGuard, responseGuard)

    internal fun deepSeek(context: Context, wireGuard: okhttp3.Interceptor? = null,
                         responseGuard: okhttp3.Interceptor? = null): LLMProvider {
        val metered = client(context)
        val selected = if (wireGuard == null && responseGuard == null) metered else metered.newBuilder().apply {
            wireGuard?.let { addNetworkInterceptor(it) }
            responseGuard?.let { addInterceptor(it) }
        }.build()
        return DeepSeekNativeProvider({ GroqKeyStore(context, "deepseek").read() }, client = selected)
    }

    fun create(context: Context, freeFirstChat: Boolean = false): LLMProvider = modelOverride?.invoke(context)
        ?: GeminiFallbackProvider(
            primary(context),
            backup = BackupRoute.of(context),
            online = { BackupMind.online(context) },
            gemini = { body -> org.ecangi.agent.cleanv2.GeminiVisionClient({ GroqKeyStore(context, "gemini").read() }).generate(body) },
            geminiReady = { runCatching { GroqKeyStore(context, "gemini").read().isNotBlank() }.getOrDefault(false) })
            .also { if (freeFirstChat) {
                it.freeFirst = org.ecangi.agent.iaaa.provider.FreeProviderRuntime.route(context)
                it.freePaidPrimary = org.ecangi.agent.iaaa.provider.FreeProviderRuntime.paidProvider(context)
            } }

    fun createReadWebTool(ledger: SourceLedger): NativeTool = readWebToolOverride?.invoke(ledger)
        ?: ReadWebPageNativeTool(ledger)
}
