package org.ecangi.agent

/** Approval is scoped to the immediately preceding assistant proposal, never a free-standing yes. */
object ConversationalApproval {
    private val affirmative = Regex("(?iu)^\\s*(نعم|أوافق|موافق|اي|إي|ايوه|yes|ok|okay|approve|confirm|sure)[\\s.!؟،]*$")
    private val noteProposal = Regex("(?iu)(ملاحظ|دوّن|تدوين|حفظ|احفظ|note|save|store|record)")
    fun allowsNoteSave(goal: String, history: List<ChatLine>): Boolean {
        if (Regex("(?iu)\\b(save|store|remember|record)\\b|احفظ|خزّن|سجّل|دوّن").containsMatchIn(goal)) return true
        if (!affirmative.matches(goal)) return false
        val last = history.lastOrNull { it.content.isNotBlank() && !(it.role == "user" && it.content.trim() == goal) }
        return last?.role == "assistant" && noteProposal.containsMatchIn(last.content)
    }
    fun allowsReminder(goal: String, history: List<ChatLine>): Boolean {
        if (!affirmative.matches(goal)) return false
        val prior = history.filterNot { it.role == "user" && it.content.trim() == goal }
        val assistant = prior.lastOrNull() ?: return false
        if (assistant.role != "assistant") return false
        val proposal = Regex("(?iu)تذكير|ذكر|remind|reminder|notification|إشعار")
        if (!proposal.containsMatchIn(assistant.content)) return false
        return prior.dropLast(1).lastOrNull { it.role == "user" }?.content?.let { proposal.containsMatchIn(it) } == true
    }
}
