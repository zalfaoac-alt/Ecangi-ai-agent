package org.ecangi.agent

/** Redact common provider tokens before displaying or exporting errors. */
object SecretRedactor {
    private val patterns = listOf(
        Regex("(?i)gsk_[a-z0-9_-]{3,}"),
        Regex("(?i)sk-or-v1-[a-z0-9_-]{3,}"),
        Regex("(?i)sk-(?!or-v1-)[a-z0-9_-]{3,}"),
        Regex("AIza[0-9A-Za-z_-]{3,}"),
        Regex("(?i)Bearer\\s+[^\\s]+")
    )
    fun sanitizeErrorMessage(message: String): String {
        var safe = message
        patterns.forEachIndexed { i, pattern ->
            safe = pattern.replace(safe) { match ->
                when (i) {
                    0 -> "gsk_***"
                    1 -> "sk-or-v1-***"
                    2 -> "sk-***"
                    3 -> "AIza***"
                    else -> "Bearer [REDACTED]"
                }
            }
        }
        return safe
    }
}
