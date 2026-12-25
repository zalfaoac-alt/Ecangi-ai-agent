package org.ecangi.agent.iaaa

import java.io.IOException

/** Typed provider errors, so the screen never guesses the cause from message text. */
class DeepSeekKeyMissing : IllegalArgumentException("DeepSeek API key missing")
class GeminiKeyMissing : IllegalArgumentException("Gemini Vision API key missing")
class GeminiModelUnavailable(detail: String) : IOException("Image analysis model unavailable: $detail")
class GeminiBusy(val code: Int) : IOException("Gemini Vision busy (HTTP $code)")

object ProviderErrors {
    /** Key, balance (402) and rate-limit (429) problems must reach the owner as such, never as a connection problem. */
    fun isCredential(e: Throwable): Boolean = e is DeepSeekKeyMissing || e is GeminiKeyMissing || e is ProviderFailure.Unavailable ||
        e is org.ecangi.agent.iaaa.provider.CompatibleHttpError ||
        Regex("HTTP (401|402|403|429)").containsMatchIn(e.message.orEmpty())
}
