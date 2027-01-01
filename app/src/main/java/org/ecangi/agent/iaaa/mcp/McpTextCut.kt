package org.ecangi.agent.iaaa.mcp

/** Cuts server text to what fits the model-facing result, never inside a surrogate pair, and says that it did. */
internal object McpTextCut {
    const val LIMIT = 5_000
    class Cut(val text: String, val truncated: Boolean)

    fun cut(text: String, limit: Int = LIMIT): Cut {
        if (text.length <= limit) return Cut(text, false)
        val head = text.take(limit)
        return Cut(if (head.last().isHighSurrogate()) head.dropLast(1) else head, true)
    }
}
