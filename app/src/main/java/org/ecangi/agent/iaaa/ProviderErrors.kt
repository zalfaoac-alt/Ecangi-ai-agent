package org.ecangi.agent.iaaa

import java.io.IOException

/** Typed provider errors, so the screen never guesses the cause from message text. */
class DeepSeekKeyMissing : IllegalArgumentException("DeepSeek API key missing")
class GeminiKeyMissing : IllegalArgumentException("Gemini Vision API key missing")
class GeminiModelUnavailable(detail: String) : IOException("Image analysis model unavailable: $detail")
class GeminiBusy(code: Int) : IOException("Gemini Vision busy (HTTP $code)")

object ProviderErrors {
    /** Credential problems must reach the owner as such, never as a connection problem. */
    fun isCredential(e: Throwable): Boolean = e is DeepSeekKeyMissing || e is GeminiKeyMissing ||
        Regex("HTTP (401|403)").containsMatchIn(e.message.orEmpty())
}
