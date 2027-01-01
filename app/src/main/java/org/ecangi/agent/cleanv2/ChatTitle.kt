package org.ecangi.agent.cleanv2

/** The name a new chat gets from his first message, until he gives it another. */
internal object ChatTitle {
    private const val MAX = 40
    private const val SHORTEST_CUT = 20
    private val marks = Regex("^\\s*(?:(?:#{1,6}|[>*•-])\\s+)+")
    private val spaces = Regex("\\s+")

    /** His first line, cut between words; a file sent without words gives its own name. */
    fun of(words: String, attachment: String?): String {
        if (attachment != null && (words.isBlank() || words.trim() in defaults(attachment))) return cut(fileName(attachment))
        val line = words.lineSequence().map { it.replace(marks, "").replace(spaces, " ").trim() }.firstOrNull { it.isNotEmpty() }
        return cut(line.orEmpty())
    }

    /** The words Eagle itself writes when a file is sent alone. */
    private fun defaults(attachment: String) = listOf("ar", "en", "fr").map { SendPlan.defaultPrompt(attachment, it) }

    private fun fileName(attachment: String) = attachment.substringAfterLast('/').substringBeforeLast('.').replace(spaces, " ").trim()

    private fun cut(text: String): String {
        if (text.length <= MAX) return text
        val part = text.take(MAX).trimEnd { it.isHighSurrogate() }
        val space = part.lastIndexOf(' ')
        val whole = text[MAX] == ' ' || space < SHORTEST_CUT
        return (if (whole) part else part.take(space)).trimEnd() + "…"
    }
}
