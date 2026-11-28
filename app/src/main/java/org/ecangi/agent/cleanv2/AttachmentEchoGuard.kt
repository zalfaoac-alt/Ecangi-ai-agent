package org.ecangi.agent.cleanv2

import java.util.Locale
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.ToolExecutionRecord

/** Multiset word overlap: copied words divided by all reply words, including repeated words. */
internal object AttachmentEchoGuard {
    const val MAX_OVERLAP_PERCENT = 60
    const val REJECTION_REASON = "attachment_word_overlap"
    const val REJECTION_TEXT = "رُفضت الإجابة لأنها تكرر محتوى المرفق بدلاً من الإجابة عنه. (attachment_word_overlap)"
    private val WORD = Regex("[\\p{L}\\p{M}\\p{N}]+")

    private fun words(text: String): Sequence<String> =
        WORD.findAll(text.lowercase(Locale.ROOT)).map { it.value }

    data class Decision(val text: String, val reason: String?)

    fun finish(attachment: String, reply: ChatTurn.Reply, records: List<ToolExecutionRecord>,
               question: String): ChatTurn.Reply {
        val decision = check(attachment, reply.message.content)
        if (decision.reason != null) return ChatTurn.Reply(ChatMessage("assistant", decision.text), null, null)
        return ActionHonesty.attach(reply, records, question)
    }

    fun check(attachment: String, reply: String): Decision {
        val remaining = words(attachment).groupingBy { it }.eachCount().toMutableMap()
        if (remaining.isEmpty()) return Decision(reply, null)
        var total = 0L
        var copied = 0L
        for (word in words(reply)) {
            total++
            val count = remaining[word] ?: 0
            if (count > 0) {
                copied++
                remaining[word] = count - 1
            }
        }
        return if (total > 0 && copied * 100 > total * MAX_OVERLAP_PERCENT)
            Decision(REJECTION_TEXT, REJECTION_REASON)
        else Decision(reply, null)
    }
}
