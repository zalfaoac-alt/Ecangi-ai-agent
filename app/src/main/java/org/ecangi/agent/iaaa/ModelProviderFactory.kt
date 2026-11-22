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

    fun create(context: Context): LLMProvider = modelOverride?.invoke(context)
        ?: DeepSeekNativeProvider({ GroqKeyStore(context, "deepseek").read() })

    fun createReadWebTool(ledger: SourceLedger): NativeTool = readWebToolOverride?.invoke(ledger)
        ?: ReadWebPageNativeTool(ledger)
}
