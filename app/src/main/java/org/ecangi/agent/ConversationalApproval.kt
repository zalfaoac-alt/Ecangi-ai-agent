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
}
