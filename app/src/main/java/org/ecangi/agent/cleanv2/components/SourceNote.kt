package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.AnswerSourceFlow

/** Counts the lines of a structured answer that are not backed by a source, for its single verification note. */
internal object SourceNote {
    private val BACKED_TYPES = setOf("analysis", "fact")

    fun unverified(lines: List<AnswerSourceFlow.Line>): Int = lines.count {
        it.type != "calc" && !(it.status == AnswerSourceFlow.Status.SUPPORTED && it.type in BACKED_TYPES)
    }
}
