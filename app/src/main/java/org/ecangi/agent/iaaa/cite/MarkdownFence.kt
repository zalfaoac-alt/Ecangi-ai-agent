package org.ecangi.agent.iaaa.cite

/** A fenced block closes only with the same character and at least its opening length. */
internal data class MarkdownFence(val marker: Char, val size: Int, val language: String) {
    fun closes(line: String): Boolean {
        val text = line.trimStart()
        val count = text.takeWhile { it == marker }.length
        return count >= size && text.drop(count).isBlank()
    }

    companion object {
        private const val MIN_LENGTH = 3

        fun open(line: String): MarkdownFence? {
            val text = line.trimStart()
            val marker = text.firstOrNull()?.takeIf { it == '`' || it == '~' } ?: return null
            val count = text.takeWhile { it == marker }.length
            return if (count >= MIN_LENGTH) MarkdownFence(marker, count, text.drop(count).trim()) else null
        }

        fun advance(current: MarkdownFence?, line: String): MarkdownFence? =
            if (current == null) open(line) else current.takeUnless { it.closes(line) }
    }
}
