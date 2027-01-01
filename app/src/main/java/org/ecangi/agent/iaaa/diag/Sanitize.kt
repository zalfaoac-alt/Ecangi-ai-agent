package org.ecangi.agent.iaaa.diag

import org.ecangi.agent.iaaa.deepmemory.SecretFilter

/**
 * Phase 5A: every string kept or exported by diagnostics passes here. Secrets (keys, card numbers, passwords, OTPs),
 * bearer tokens, long opaque tokens, URL query strings and e-mail addresses are masked. Diagnostics never keep
 * message, page, file or photo contents — only types, codes, counts and short sanitized texts.
 */
object Sanitize {
    private val RULES = listOf(
        // R7.5: plain, escaped (\") and nested JSON; a value may itself contain escaped quotes.
        Regex("(?i)(\\\\?\")((?:access_|refresh_|id_)?token|api[_-]?key|apikey|secret|client_secret|password|passwd|pwd|authorization|auth|key|cookie|session)\\\\?\"\\s*:\\s*\\\\?\"(?:\\\\.|[^\"\\\\])*\\\\?\"") to "$1$2$1:$1•••$1",
        Regex("(https?://)[^/\\s:@]+:[^/\\s@]+@") to "$1•••@",
        Regex("(?i)bearer\\s+[A-Za-z0-9._~+/=-]+") to "bearer •••",
        Regex("(?i)\\b(?:api[_-]?key|token|secret|authorization|auth|password|passwd|cookie)\\s*[:=]\\s*\\S+") to "•••=•••",
        Regex("(https?://[^\\s?#]+)[?#]\\S*") to "$1?•••",
        Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}") to "•••@•••",
        Regex("(?<![A-Za-z0-9])[A-Za-z0-9_+/=-]{32,}(?![A-Za-z0-9])") to "•••"
    )

    fun text(raw: String?, max: Int = 400): String {
        if (raw.isNullOrEmpty()) return ""
        val masked = RULES.fold(SecretFilter.mask(raw)) { t, (r, by) -> r.replace(t, by) }
        return masked.replace(Regex("\\s+"), " ").trim().take(max)
    }

    /** R7.5: every text of an incident, for objects returned to callers as well as stored ones; the fingerprint is kept. */
    fun incident(i: Incident) = i.copy(title = text(i.title, 200), expected = text(i.expected, 300), observed = text(i.observed, 300),
        evidence = i.evidence.map { text(it, 300) }, builds = i.builds.map { text(it, 60) }, traceId = text(i.traceId, 64),
        subject = text(i.subject, 64), component = text(i.component, 40), rule = text(i.rule, 60),
        history = i.history.map { it.copy(build = text(it.build, 60)) })

    /** Top frames of our own code (where to look), sanitized; other frames are only counted. */
    fun frames(t: Throwable, max: Int = 6): List<String> = t.stackTrace
        .filter { it.className.startsWith("org.ecangi") }.take(max)
        .map { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
}
