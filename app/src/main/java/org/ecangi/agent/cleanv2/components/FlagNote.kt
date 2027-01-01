package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.cite.MarkdownLite

/** A flag is a short mark; its words are said once for the whole answer, not after every sentence. */
internal object FlagNote {
    fun text(derived: Boolean, unverifiedLabel: String, derivedLabel: String, glyphOnly: Boolean): String = when {
        derived -> if (glyphOnly) "↑" else "↑ $derivedLabel"
        else -> if (glyphOnly) "⚠" else "⚠ $unverifiedLabel"
    }

    /** The one note under an answer that carries flags: what each mark means; empty when there are none. */
    fun lines(markdown: String, unverifiedLabel: String, derivedLabel: String): List<String> = listOfNotNull(
        "⚠ $unverifiedLabel".takeIf { markdown.contains(MarkdownLite.FLAG_UNVERIFIED) },
        "↑ $derivedLabel".takeIf { markdown.contains(MarkdownLite.FLAG_DERIVED) }
    )
}
