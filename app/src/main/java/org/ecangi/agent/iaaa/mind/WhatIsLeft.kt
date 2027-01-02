package org.ecangi.agent.iaaa.mind

import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.cite.VerificationCodec

/**
 * What the separate check still held against the answer he gets, after the mind had its chance to correct it. He sees
 * it below the answer, named as an automatic check that can be wrong (Dot D4-01: the gap that stayed was known and not
 * shown).
 */
internal object WhatIsLeft {
    fun of(found: CompletionJudge.Finding?): List<String> = found?.let {
        f -> f.missing + f.untrue.map { "\"${it.first}\"" } }.orEmpty()

    fun text(left: List<String>): String = if (left.isEmpty()) "" else
        tr("⚠️ فحص آلي منفصل، وقد يخطئ، وجد أن هذا لم يكتمل أو لا يظهر في سجلّ العمل:") + "\n" +
            left.joinToString("\n") { "- $it" }

    fun attach(reply: org.ecangi.agent.cleanv2.ChatTurn.Reply,
        left: List<String>): org.ecangi.agent.cleanv2.ChatTurn.Reply {
        val note = text(left)
        if (note.isEmpty()) return reply
        fun below(body: String) = if (body.isBlank()) note else "$body\n\n$note"
        val cited = reply.cited?.let { it.copy(answer = below(it.answer.ifBlank { it.plainText })) }
        return reply.copy(message = reply.message.copy(content = below(reply.message.content),
            verification = cited?.let(VerificationCodec::encode) ?: reply.message.verification), cited = cited)
    }
}
