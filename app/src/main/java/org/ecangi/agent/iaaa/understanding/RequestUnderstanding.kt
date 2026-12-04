package org.ecangi.agent.iaaa.understanding

import org.ecangi.agent.iaaa.ActionPolicy
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.cite.DeepAnalysis
import org.ecangi.agent.iaaa.cite.EvidenceScope
import org.ecangi.agent.iaaa.cite.ResearchNeed
import org.ecangi.agent.iaaa.understanding.RequestPlan.Decision
import org.ecangi.agent.iaaa.understanding.RequestPlan.Intent
import org.json.JSONArray
import org.json.JSONObject

/** One plan per owner message, made before the answer and reused by every later step of the same turn. */
internal object RequestUnderstanding {
    private val ATTACHMENT = Regex("^(?:Document|Image file|Audio file): (.+)$", RegexOption.MULTILINE)
    private val cache = object : LinkedHashMap<String, RequestPlan>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, RequestPlan>) = size > 8
    }

    fun attachmentName(prompt: String): String? =
        if (prompt.startsWith(ActionPolicy.QUESTION_PREFIX)) ATTACHMENT.find(prompt)?.groupValues?.get(1)?.trim() else null

    /** Plans the turn with [provider] (null: no planner, e.g. offline or in tests) and remembers the result. */
    suspend fun prepare(provider: LLMProvider?, prompt: String, earlier: List<Pair<String, String>>,
                        confirmed: List<String> = emptyList()): RequestPlan {
        synchronized(cache) { cache[prompt] }?.let { return it }
        val turn = RequestPlanner.Turn(ActionPolicy.userQuestion(prompt), earlier, confirmed, attachmentName(prompt),
            java.time.LocalDate.now().toString(), java.time.ZoneId.systemDefault().id)
        val plan = provider?.let { RequestPlanner(it).plan(turn) } ?: RequestPlan.unavailable()
        synchronized(cache) { cache[prompt] = plan; byOwnerText[turn.ownerText] = plan }
        return plan
    }

    fun cached(prompt: String): RequestPlan? = synchronized(cache) { cache[prompt] }

    private val byOwnerText = object : LinkedHashMap<String, RequestPlan>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, RequestPlan>) = size > 8
    }

    /**
     * Plan binding: may this consequential tool run for his message? Without a model plan (offline, planner
     * failed, or no planner) the earlier rules decide alone. Correcting a saved fact may update memory.
     */
    fun planAllows(ownerText: String, tool: String): Boolean {
        val plan = synchronized(cache) { byOwnerText[ownerText] } ?: return true
        if (!plan.fromModel) return true
        return plan.steps.any { it.intent.tool == tool } || (tool == "remember" && plan.steps.any { it.intent == Intent.CORRECT })
    }

    /** Was the last answer a research report? A short follow-up then stays with research. */
    fun previousWasResearch(context: List<Pair<String, String>>): Boolean =
        context.lastOrNull { it.first == "assistant" }?.second?.let {
            runCatching { JSONObject(it.substringBefore('\n')).optString("mode").equals("research", true) }.getOrDefault(false)
        } == true

    /** The separate deep-research engine runs only for a deep question whose plan needs the web. */
    fun deepResearch(plan: RequestPlan?, prompt: String): Boolean {
        val question = ActionPolicy.userQuestion(prompt)
        return !prompt.startsWith(ActionPolicy.QUESTION_PREFIX) && DeepAnalysis.isDeep(question) &&
            (if (plan?.fromModel == true) plan.wantsWeb else ResearchNeed.route(question, false, false) == ResearchNeed.Route.RESEARCH_STRONG)
    }

    /** Deep-analysis instructions for the system prompt, decided before the plan exists. */
    fun deepSystem(question: String, system: JSONArray): JSONArray =
        if (EvidenceScope.resolve(question) == EvidenceScope.SUPPLIED || deepResearch(null, question))
            DeepAnalysis.systemFor(question, system) else system

    /** Research route for the orchestrator. Without a model plan the earlier research rule decides. */
    fun route(plan: RequestPlan?, question: String, prompt: String, previousWasResearch: Boolean, scope: EvidenceScope):
        ResearchNeed.Route = when {
            plan == null || !plan.fromModel ->
                ResearchNeed.route(question, prompt.startsWith(ActionPolicy.QUESTION_PREFIX), previousWasResearch, scope)
            plan.decision == Decision.CLARIFY -> ResearchNeed.Route.CLARIFY
            plan.steps.any { it.intent == Intent.RESEARCH } -> ResearchNeed.Route.RESEARCH_STRONG
            else -> ResearchNeed.Route.CHAT
        }

    /** Guidance for the answering model. It describes his request; it never grants permission. */
    /** The text the owner approved earlier: the first quoted phrase in an earlier assistant turn, or null. */
    fun quotedEarlierText(context: List<Pair<String, String>>): String? =
        context.asReversed().filter { it.first == "assistant" }.asSequence()
            .mapNotNull { Regex("[«\"“‘]([^»\"”’]{2,200})[»\"”’]").find(it.second)?.groupValues?.get(1)?.trim() }
            .firstOrNull()

    fun hint(plan: RequestPlan, available: Set<String>, earlierText: String? = null): String? {
        if (!plan.fromModel) return null
        val lines = mutableListOf<String>()
        if (plan.decision == Decision.CLARIFY) {
            lines += "Before doing anything, ask the owner one short question in his language" +
                (if (plan.clarifyQuestion.isNotBlank()) ", for example: ${plan.clarifyQuestion}" else ".")
            return lines.joinToString(" ")
        }
        lines += "The owner's message has ${plan.steps.size} goal(s); handle every one: " +
            plan.steps.mapIndexed { i, s -> "${i + 1}) ${s.intent.name.lowercase()} — ${s.target}" }.joinToString("; ") + "."
        if (plan.order.isNotEmpty()) lines += "Order that matters: " +
            plan.order.joinToString(", ") { (a, b) -> "${a + 1} before ${b + 1}" } + " (use each result in the next)."
        val path = plan.tools.filter { it in available }
        if (path.isNotEmpty()) lines += "Tools these goals need: ${path.joinToString(", ")}. All approvals and limits still apply."
        when (plan.context) {
            RequestPlan.Context.EARLIER -> lines += "Resolve the reference from the earlier turns already supplied. " +
                "If an earlier turn quotes the approved message text, reuse that exact text word for word in the new draft; " +
                "ask only when no such text appears in the earlier turns." +
                (earlierText?.let { " The approved text is exactly: \"$it\"." } ?: "")
            RequestPlan.Context.SAVED -> lines += "Use only confirmed owner memory already supplied as data. Ask if the value is missing."
            RequestPlan.Context.NONE -> {}
        }
        plan.constraints.forEach { lines += it.note }
        if (plan.outward) lines += "Sending, calling or sharing happens only after the owner approves it in the app. " +
            "Prepare it by calling the matching tool; never say that WhatsApp, a call or a message was opened or prepared unless the tool result confirms it."
        else lines += "Nothing in this request asks to send, call or share; do not do so."
        return lines.joinToString(" ")
    }

    fun addHint(plan: RequestPlan?, messages: JSONArray, available: Set<String>, earlierText: String? = null) {
        plan?.let { hint(it, available, earlierText) }?.let { messages.put(JSONObject().put("role", "system").put("content", it)) }
    }
}
