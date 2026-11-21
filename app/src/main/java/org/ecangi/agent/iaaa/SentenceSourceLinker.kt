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

        fun sentence(visible: String, ids: List<String>): Sentence {
            val unknown = ids.any { !uuid.matches(it) || it.lowercase(Locale.ROOT) !in known }
            val reason = when {
                ids.isEmpty() -> "no_source"
                unknown -> "unknown_source"
                else -> null
            }
            return Sentence(
                visible,
                ids,
                if (reason == null) "LINKED" else "UNVERIFIED",
                reason
            )
        }

        val leadingIds = mutableListOf<String>()

        fun finish() {
            val raw = current.toString().trim()
            current.setLength(0)
            if (raw.isEmpty()) return

            val ids = sourceTag.findAll(raw).map { it.groupValues[1] }.distinct().toList()
            val visible = raw.replace(sourceTag, "")
                .replace(spaceBeforePunctuation, "$1").trim()
            if (visible.isEmpty()) {
                if (ids.isNotEmpty()) {
                    if (result.isNotEmpty()) {
                        val previous = result.last()
                        result[result.lastIndex] = sentence(
                            previous.text,
                            (previous.sourceIds + ids).distinct()
                        )
                    } else {
                        leadingIds.addAll(ids.filterNot { it in leadingIds })
                    }
                }
                return
            }

            val combinedIds = (leadingIds + ids).distinct()
            leadingIds.clear()
            result.add(sentence(visible, combinedIds))
        }

        var index = 0
        while (index < answer.length) {
            // Consume complete tags atomically, even if an ID contains punctuation.
            val tag = if (answer[index] == '[') {
                sourceTag.find(answer, index)?.takeIf { it.range.first == index }
            } else null
            if (tag != null) {
                current.append(tag.value)
                index = tag.range.last + 1
                continue
            }

            val character = answer[index++]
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
        if (leadingIds.isNotEmpty()) {
            // An orphan tag must remain observable rather than being discarded.
            result.add(Sentence("", leadingIds.toList(), "UNVERIFIED", "no_sentence"))
        }
        return result
    }
}
