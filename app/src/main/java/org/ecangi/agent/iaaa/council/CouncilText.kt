package org.ecangi.agent.iaaa.council

/** Cuts text without splitting a character made of two UTF-16 units (emoji, rare scripts). */
internal object CouncilText {
    fun cut(text: String, limit: Int): String {
        if (text.length <= limit) return text
        val end = if (limit > 0 && text[limit - 1].isHighSurrogate()) limit - 1 else limit
        return text.substring(0, end.coerceAtLeast(0))
    }
}
