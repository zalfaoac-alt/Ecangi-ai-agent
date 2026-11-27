package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.components.ChatMessage

/**
 * What one send does to the conversation. A send that fails before any answer keeps its user bubble,
 * marked "not sent"; Retry reuses that same bubble (same text and attachment) instead of adding another.
 */
object SendPlan {
    data class Failed(val message: ChatMessage, val attachment: String?)

    data class Plan(val prompt: String, val attachment: String?, val user: ChatMessage,
                    val previous: List<ChatMessage>, val messages: List<ChatMessage>)

    fun fresh(messages: List<ChatMessage>, input: String, attachment: String?): Plan? {
        // An attachment alone is enough to send: the message then says what to do with it.
        val prompt = input.trim().ifEmpty { attachment?.let { defaultPrompt(it) } ?: return null }
        val user = ChatMessage("user", prompt, attachment = attachment)
        return Plan(prompt, attachment, user, messages.takeLast(10), messages + user)
    }

    fun retry(messages: List<ChatMessage>, failed: Failed): Plan {
        val index = messages.indexOfLast { it == failed.message }
        val before = if (index >= 0) messages.subList(0, index) else messages
        val after = if (index >= 0) messages else messages + failed.message
        return Plan(failed.message.content, failed.attachment, failed.message, before.takeLast(10), after)
    }

    fun notSentLabel(question: String): String = when (org.ecangi.agent.iaaa.ToolLimitEnding.languageOf(question)) {
        "ar" -> "لم يُرسل"
        "fr" -> "Non envoyé"
        else -> "Not sent"
    }

    fun retryLabel(question: String): String = when (org.ecangi.agent.iaaa.ToolLimitEnding.languageOf(question)) {
        "ar" -> "إعادة المحاولة"
        "fr" -> "Réessayer"
        else -> "Retry"
    }

    /**
     * "Answer again": the question before the last answer is sent once more (same text and attachment).
     * The earlier answer stays in the conversation, so nothing is lost; the new one comes after it.
     */
    fun regenerate(messages: List<ChatMessage>): Failed? {
        if (messages.lastOrNull()?.role != "assistant") return null
        val user = messages.lastOrNull { it.role == "user" } ?: return null
        return Failed(user, user.attachment)
    }

    /** In the phone's language, so an English or French owner gets an answer in his language. */
    fun defaultPrompt(attachment: String, language: String = java.util.Locale.getDefault().language): String {
        val image = FilePickerHelper.isImage(attachment)
        return when (language) {
            "en" -> if (image) "Analyse the image" else "Read the file and summarise it"
            "fr" -> if (image) "Analyse l'image" else "Lis le fichier et résume-le"
            else -> if (image) "حلّل الصورة" else "اقرأ الملف ولخّصه"
        }
    }
}
