package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.ToolLimitEnding

/**
 * STR-07, STR-14: what Eagle had already written when he pressed Stop, or when the connection broke, stays in the
 * conversation. It is marked as unfinished and unchecked, so it is never taken for a complete answer.
 */
internal object InterruptedAnswer {
    fun of(draft: String, question: String): ChatMessage? = draft.trim().takeIf { it.isNotEmpty() }
        ?.let { ChatMessage("assistant", it, unverifiedLabel = label(question)) }

    fun label(question: String): String = when (ToolLimitEnding.languageOf(question)) {
        "ar" -> "توقّف الجواب هنا قبل أن يكتمل، ولم يُراجَع."
        "fr" -> "La réponse s'est arrêtée ici, avant la fin et sans vérification."
        else -> "The answer stopped here, unfinished and unchecked."
    }
}
