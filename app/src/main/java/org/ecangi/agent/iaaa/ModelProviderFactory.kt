package org.ecangi.agent.iaaa

import android.content.Context
import androidx.annotation.VisibleForTesting
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.diag.Service
import org.ecangi.agent.iaaa.diag.ServiceWatch
import org.ecangi.agent.iaaa.provider.BackupMind
import org.ecangi.agent.iaaa.provider.BackupRoute
import org.ecangi.agent.iaaa.provider.FreeProviderPolicy
import org.ecangi.agent.iaaa.provider.ProviderMode
import org.ecangi.agent.iaaa.spend.SpendMeter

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
        .addInterceptor(ProviderMode.paidGuard(context.applicationContext))
        .addInterceptor(UsageLedger(java.io.File(context.applicationContext.filesDir, "usage.json")))
        .addInterceptor(spendInterceptor(context.applicationContext))
        .eventListenerFactory(org.ecangi.agent.iaaa.diag.ServiceWatchDeadline.factory())
        .addInterceptor(ServiceWatch.on(Service.Kind.DEEPSEEK))
        .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS).readTimeout(90, java.util.concurrent.TimeUnit.SECONDS)
        .callTimeout(120, java.util.concurrent.TimeUnit.SECONDS).build().also { metered = it }

    private fun spendInterceptor(app: Context): org.ecangi.agent.iaaa.spend.SpendInterceptor {
        val store = SpendMeter.Store(app)
        fun text() = org.ecangi.agent.cleanv2.AppLanguage.localized(app)
        return org.ecangi.agent.iaaa.spend.SpendInterceptor({ store.status(SpendMeter.DEEPSEEK) },
            { at, micros -> store.record(SpendMeter.DEEPSEEK, at, micros) },
            { s -> if (s.beyondCounting) text().getString(org.ecangi.agent.R.string.independence_unknown_spend)
                else org.ecangi.agent.iaaa.spend.SpendText.closed(text(), "DeepSeek", s, s.month + (s.atMost ?: 0L)) },
            unknown = { at, atMost -> store.record(SpendMeter.DEEPSEEK, at, null, atMost) },
            admission = org.ecangi.agent.iaaa.spend.SpendInterceptor.Admission({ at -> store.statusAt(SpendMeter.DEEPSEEK, at) }, store))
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
        return DeepSeekNativeProvider({
            ProviderMode.requirePaidAllowed(context)
            GroqKeyStore(context, "deepseek").read()
        }, client = selected)
    }

    /** The service and model that normally answer him; a fallback names itself above its reply. */
    internal fun mind(context: Context): String =
        if (FreeProviderPolicy(context).mode == ProviderMode.FREE_ONLY) "only the free services in his settings"
        else BackupMind.main(context)?.model?.let { it.name + " / " + it.model }
            ?: ("DeepSeek / " + DeepSeekNativeProvider.DEFAULT_MODELS.first())

    /** He chose one kind of service, so nothing else answers in its place. */
    private fun alone(context: Context): Boolean = FreeProviderPolicy(context).mode.let {
        it == ProviderMode.PAID_ONLY || it == ProviderMode.FREE_ONLY }

    /** [freeFirstChat]: work on his own conversation or order, which his consent for a free service covers. */
    fun create(context: Context, freeFirstChat: Boolean = false): LLMProvider = modelOverride?.invoke(context)
        ?: GeminiFallbackProvider(
            primary(context),
            backup = if (alone(context)) null else BackupRoute.of(context),
            online = { BackupMind.online(context) },
            gemini = { body -> org.ecangi.agent.cleanv2.GeminiVisionClient({ GroqKeyStore(context, "gemini").read() }).generate(body) },
            geminiReady = { !alone(context) &&
                runCatching { GroqKeyStore(context, "gemini").read().isNotBlank() }.getOrDefault(false) })
            .also { it.told = org.ecangi.agent.iaaa.provider.ServiceTold.of(context) }
            .also { if (freeFirstChat) {
                it.freeFirst = org.ecangi.agent.iaaa.provider.FreeProviderRuntime.route(context)
                it.paidFirst = org.ecangi.agent.iaaa.provider.FreeChatRoutes.paidFirst(context)
                it.freePaidPrimary = org.ecangi.agent.iaaa.provider.FreeProviderRuntime.paidProvider(context)
            } }

    fun createReadWebTool(ledger: SourceLedger): NativeTool = readWebToolOverride?.invoke(ledger)
        ?: ReadWebPageNativeTool(ledger)
}
