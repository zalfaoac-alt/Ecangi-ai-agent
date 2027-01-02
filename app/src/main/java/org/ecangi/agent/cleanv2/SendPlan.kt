package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.components.ChatMessage

/**
 * What one send does to the conversation. A send that fails before any answer keeps its user bubble,
 * marked "not sent"; Retry reuses that same bubble (same text and attachment) instead of adding another.
 */
object SendPlan {
    data class Failed(val message: ChatMessage, val attachment: String?, val interrupted: Boolean = false)

    /** A durable unanswered user bubble is not proof that its actions did not execute. Never retry automatically. */
    fun interrupted(messages: List<ChatMessage>): Failed? = messages.lastOrNull()?.takeIf { it.role == "user" }
        ?.let { Failed(it, it.attachment, interrupted = true) }

    fun interruptedNotice(question: String): String = when (org.ecangi.agent.iaaa.ToolLimitEnding.languageOf(
        question)) {
        "ar" -> "لم يكتمل الطلب السابق. تحقّق من أي إجراء سابق قبل إعادة المحاولة."
        "fr" -> "La demande précédente a été interrompue. Vérifiez toute action précédente avant de réessayer."
        else -> "The previous request was interrupted. Check any earlier action before retrying."
    }

    fun interruptedLabel(question: String): String = when (org.ecangi.agent.iaaa.ToolLimitEnding.languageOf(question)) {
        "ar" -> "لم يكتمل الطلب"
        "fr" -> "Demande interrompue"
        else -> "Request interrupted"
    }

    data class Plan(val prompt: String, val attachment: String?, val user: ChatMessage,
                    val previous: List<ChatMessage>, val messages: List<ChatMessage>)

    fun fresh(messages: List<ChatMessage>, input: String, attachment: String?): Plan? =
        fresh(messages, input, listOfNotNull(attachment))

    fun fresh(messages: List<ChatMessage>, input: String, files: List<String>): Plan? {
        val attachment = files.firstOrNull()
        // An attachment alone is enough to send: the message then says what to do with it.
        val prompt = input.trim().ifEmpty { attachment?.let { defaultPrompt(it) } ?: return null }
        val user = ChatMessage("user", prompt, attachment = attachment, moreAttachments = files.drop(1))
        return Plan(prompt, attachment, user, ChatFiles.recent(messages), messages + user)
    }

    fun retry(messages: List<ChatMessage>, failed: Failed): Plan {
        val index = messages.indexOfLast { it == failed.message }
        val before = if (index >= 0) messages.subList(0, index) else messages
        val after = if (index >= 0) messages else messages + failed.message
        return Plan(failed.message.content, failed.attachment, failed.message, ChatFiles.recent(before), after)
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
        if (messages.lastOrNull()?.let { it.role == "assistant" && it.progress == null } != true) return null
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
