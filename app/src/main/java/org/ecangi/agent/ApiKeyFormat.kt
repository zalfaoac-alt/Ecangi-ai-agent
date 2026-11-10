package org.ecangi.agent

/** Local format check only: a valid prefix does not prove authorization or connectivity. */
object ApiKeyFormat {
    fun isValid(provider: String, raw: String): Boolean {
        val key = raw.trim()
        if (key != raw || key.length !in 12..4096 || key.any { it.isWhitespace() }) return false
        return when (provider.lowercase()) {
            "groq" -> key.startsWith("gsk_") && key.length > 12
            "gemini" -> key.startsWith("AIza") && key.length >= 30
            "deepseek" -> key.startsWith("sk-") && key.length > 12
            "openrouter" -> key.startsWith("sk-or-") && key.length > 12
            // Cloudflare tokens vary by token type; do not reject on a speculative prefix.
            "cloudflare" -> key.length >= 20
            else -> false
        }
    }
}
