package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.components.ChatMessage
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * What one send does to the conversation. A send that fails before any answer keeps its user bubble,
 * marked "not sent"; Retry reuses that same bubble (same text and attachment) instead of adding another.
 */
object SendPlan {
    data class Failed(val message: ChatMessage, val attachment: String?, val researchSaved: Boolean = false)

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

    fun withReplyAtOrigin(messages: List<ChatMessage>, original: ChatMessage, reply: ChatMessage,
                          resumeOlderResearch: Boolean): List<ChatMessage> {
        if (!resumeOlderResearch) return messages + reply
        val origin = messages.indexOfLast { it == original }
        check(origin >= 0 && messages.getOrNull(origin + 1)?.role != "assistant") { "Research bubble changed" }
        return messages.toMutableList().apply { add(origin + 1, reply) }
    }

    fun notSentLabel(question: String): String = when (org.ecangi.agent.iaaa.ToolLimitEnding.languageOf(question)) {
        "ar" -> "لم يُرسل"
        "fr" -> "Non envoyé"
        else -> "Not sent"
    }

    fun researchPausedLabel(question: String): String = when (org.ecangi.agent.iaaa.ToolLimitEnding.languageOf(question)) {
        "ar" -> "البحث متوقف وفيه تقدّم محفوظ"
        "fr" -> "Recherche interrompue, progression conservée"
        else -> "Research paused, progress saved"
    }

    fun researchResumeLabel(question: String): String = when (org.ecangi.agent.iaaa.ToolLimitEnding.languageOf(question)) {
        "ar" -> "استئناف البحث"
        "fr" -> "Reprendre la recherche"
        else -> "Resume research"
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


/** Owner-created UI identity, not model-supplied text. Retry uses the existing user bubble. */
internal class ResearchTurnIdentity private constructor(val sessionId: String, val turnId: String, val requireExisting: Boolean) :
    AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ResearchTurnIdentity> {
        fun of(sessionId: String, plan: SendPlan.Plan, privateTurn: Boolean, requireExisting: Boolean = false): CoroutineContext =
            if (privateTurn || sessionId.isBlank() || plan.attachment != null || plan.user.attachment != null || plan.user.role != "user" || plan.user.timestamp <= 0)
                kotlin.coroutines.EmptyCoroutineContext
            else ResearchTurnIdentity(sessionId, plan.user.timestamp.toString(), requireExisting)
    }
}


internal class TurnDeliveryFailed : Exception("The conversation result was not durably published.")

internal class ResearchPaused(val canResume: Boolean) : Exception("Research did not produce a verified report.")

internal fun pendingResearchCandidates(messages: List<ChatMessage>): List<ChatMessage> =
    messages.indices.reversed().filter { i -> messages[i].role == "user" &&
        messages[i].attachment == null && messages.getOrNull(i + 1)?.role != "assistant" }
        .take(10).map { messages[it] }

internal suspend fun pendingResearchRetry(filesDir: java.io.File, sessionId: String, messages: List<ChatMessage>,
                                  privateTurn: Boolean): SendPlan.Failed? {
    if (privateTurn) return null
    org.ecangi.agent.iaaa.research.ResearchCheckpoint.purgeExpired(filesDir)
    return pendingResearchCandidates(messages).firstNotNullOfOrNull { user ->
        if (org.ecangi.agent.iaaa.ActionPolicy.ownerForbidsPersistence(user.content)) return@firstNotNullOfOrNull null
        val checkpoint = org.ecangi.agent.iaaa.research.ResearchCheckpoint.forTurn(filesDir, sessionId,
            user.timestamp.toString(), false)
        if (checkpoint?.hasSaved() == true) SendPlan.Failed(user, null, researchSaved = true) else null
    }
}
