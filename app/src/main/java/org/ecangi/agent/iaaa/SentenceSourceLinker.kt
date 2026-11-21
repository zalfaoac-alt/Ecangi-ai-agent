package org.ecangi.agent.iaaa

import java.util.Locale

/**
 * Matches answer sentences to source IDs already present in SourceLedger.
 * Pure text processing: no storage, networking, permissions or UI changes.
 */
class SentenceSourceLinker {
    data class Sentence(
        val text: String,
        val sourceIds: List<String>,
        val status: String,
        val reason: String?
    )

    companion object {
        private val sourceTag = Regex("""\[source:([^\]\r\n]+)]""")
        private val uuid = Regex(
            """[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"""
        )
        private val spaceBeforePunctuation = Regex("""\s+([.!?؟۔])""")
        private val separators = setOf('.', '!', '?', '؟', '۔')
    }

    fun link(answer: String, existingSourceIds: Set<String>): List<Sentence> {
        if (answer.isBlank()) return emptyList()
        val known = existingSourceIds.map { it.lowercase(Locale.ROOT) }.toSet()
        val result = mutableListOf<Sentence>()
        val current = StringBuilder()

        fun finish() {
            val raw = current.toString().trim()
            current.setLength(0)
            if (raw.isEmpty()) return

            val ids = sourceTag.findAll(raw).map { it.groupValues[1] }.distinct().toList()
            val visible = raw.replace(sourceTag, "")
                .replace(spaceBeforePunctuation, "$1").trim()
            if (visible.isEmpty()) return

            val unknown = ids.any { !uuid.matches(it) || it.lowercase(Locale.ROOT) !in known }
            val reason = when {
                ids.isEmpty() -> "no_source"
                unknown -> "unknown_source"
                else -> null
            }
            result.add(Sentence(
                visible,
                ids,
                if (reason == null) "LINKED" else "UNVERIFIED",
                reason
            ))
        }

        for (character in answer) {
            when (character) {
                '\n', '\r' -> finish()
                in separators -> {
                    current.append(character)
                    finish()
                }
                else -> current.append(character)
            }
        }
        finish()
        return result
    }
}
