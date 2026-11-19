package org.ecangi.agent.cognitive

/**
 * A research prompt demands primary-source retrieval and a structured distinction
 * of externally observed evidence, inference, counter-evidence and operational ROI.
 */
object ResearchSynthesisPolicy {
    private val trigger = Regex(
        "(?i)\\b(research|investigate|market|competitor|opportunity|feasibility|analysis|analyze|study)\\b|" +
            "بحث|دراسة|تحليل|السوق|منافس|فرصة|جدوى|تحقق من مصادر")
    fun needsSources(ownerPrompt: String): Boolean = trigger.containsMatchIn(ownerPrompt)
    const val FORMAT = "For research or strategic decisions: gather primary page evidence " +
        "through search_and_index_public_web and at least two independent sources when possible. " +
        "Use these compact headings: (1) Verified source facts with exact URL and date; " +
        "(2) Cross-source connections and contradictions; (3) Gaps or operational bottlenecks; " +
        "(4) Non-obvious actionable opportunity or hypothesis; (5) Validation tests, " +
        "risks and remaining uncertainties. Separate SOURCE FACT from INFERENCE and " +
        "UNVERIFIED IDEA. Never describe an opportunity as proven profitability. " +
        "Before recommending any commerce or investment platform, verify legal/technical " +
        "eligibility for the owner's country, actual payment settlement availability, " +
        "vendor fees and current demand; unresolved eligibility blocks a definitive recommendation. " +
        "For every major claim, link the exact retrieved source and flag third-party estimates. " +
        "If sources are missing or inaccessible, state insufficient evidence, not 'no risk'. " +
        "Prefer a concise decision memo to repetitive caveat lists. Show arithmetic assumptions. " +
        "Write the conclusion first; use tables only if they improve comprehension. " +
        "No greetings, filler, raw tool receipts, hidden analysis tags or invented citations."
}
