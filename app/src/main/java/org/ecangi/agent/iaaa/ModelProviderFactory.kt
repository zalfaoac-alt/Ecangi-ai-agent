package org.ecangi.agent.iaaa

import android.content.Context
import androidx.annotation.VisibleForTesting
import org.ecangi.agent.GroqKeyStore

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
        .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS).readTimeout(90, java.util.concurrent.TimeUnit.SECONDS)
        .callTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
        .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false).build().also { metered = it }

    fun create(context: Context): LLMProvider = modelOverride?.invoke(context)
        ?: GeminiFallbackProvider(
            DeepSeekNativeProvider({ GroqKeyStore(context, "deepseek").read() }, client = client(context)),
            gemini = { body -> org.ecangi.agent.cleanv2.GeminiVisionClient({ GroqKeyStore(context, "gemini").read() }).generate(body) },
            geminiReady = { runCatching { GroqKeyStore(context, "gemini").read().isNotBlank() }.getOrDefault(false) })

    /** Tests set this to plan with a scripted model; otherwise a test model means no planner (null). */
    var plannerOverride: ((Context) -> LLMProvider?)? = null
    /** The model that plans each request before the answer (the same provider as chat; no new data destination). */
    fun createPlanner(context: Context): LLMProvider? = plannerOverride?.invoke(context) ?: if (modelOverride != null) null else
        DeepSeekNativeProvider({ GroqKeyStore(context, "deepseek").read() }, client = client(context), temperature = 0.0)

    fun createReadWebTool(ledger: SourceLedger): NativeTool = readWebToolOverride?.invoke(ledger)
        ?: ReadWebPageNativeTool(ledger)
}
