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
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/** One plan per owner message, made before the answer and reused by every later step of the same turn. */
internal object RequestUnderstanding {
    internal const val PRIVATE_HINT_HEADER = "Current turn plan (private context, not authorization):"
    private val ATTACHMENT = Regex("^(?:Document|Image file|Audio file): (.+)$", RegexOption.MULTILINE)
    internal class TurnScope(val prompt: String) : AbstractCoroutineContextElement(Key) {
        internal companion object Key : CoroutineContext.Key<TurnScope>
        var plan: RequestPlan? = null
    }

    fun attachmentName(prompt: String): String? =
        if (prompt.startsWith(ActionPolicy.QUESTION_PREFIX)) ATTACHMENT.find(prompt)?.groupValues?.get(1)?.trim() else null

    /** Plans the turn with [provider] (null: no planner, e.g. offline or in tests) and remembers the result. */
    suspend fun prepare(provider: LLMProvider?, prompt: String, earlier: List<Pair<String, String>>,
                        confirmed: List<String> = emptyList()): RequestPlan {
        val scope = coroutineContext[TurnScope]?.takeIf { it.prompt == prompt }
        scope?.plan?.let { return it }
        val turn = RequestPlanner.Turn(ActionPolicy.userQuestion(prompt), earlier, confirmed, attachmentName(prompt),
            java.time.LocalDate.now().toString(), java.time.ZoneId.systemDefault().id)
        val plan = provider?.let { RequestPlanner(it).plan(turn) } ?: RequestPlan.unavailable()
        if (scope != null) scope.plan = plan
        return plan
    }

    suspend fun cached(prompt: String): RequestPlan? = coroutineContext[TurnScope]?.takeIf {
        it.prompt == prompt || ActionPolicy.userQuestion(it.prompt) == prompt
    }?.plan

    /** A plan can restrict only this turn, and cannot confer permission otherwise missing. */
    fun planAllows(plan: RequestPlan?, tool: String): Boolean {
        if (plan?.fromModel != true) return true
        if (plan.decision == Decision.CLARIFY) return false
        val limits = plan.constraints
        if (tool in setOf("remember", "save_to_file") &&
            limits.any { it in setOf(RequestPlan.Constraint.DRAFT_ONLY, RequestPlan.Constraint.DO_NOT_PERSIST) }) return false
        if (tool in setOf("compose_message", "dial", "photos_share") &&
            limits.any { it in setOf(RequestPlan.Constraint.DRAFT_ONLY, RequestPlan.Constraint.NO_EXTERNAL_ACTION) }) return false
        return plan.steps.any { it.intent.tool == tool } || (tool == "remember" &&
            plan.steps.any { it.intent == Intent.CORRECT } && RequestPlan.Constraint.DO_NOT_PERSIST !in plan.constraints &&
            RequestPlan.Constraint.CURRENT_TURN_ONLY !in plan.constraints)
    }

    /** Applies explicit limits before offering a tool and again before execution. */
    fun toolOffered(plan: RequestPlan?, tool: String): Boolean {
        if (plan?.fromModel != true) return true
        val limits = plan.constraints
        if (plan.decision == Decision.CLARIFY) return false
        if (RequestPlan.Constraint.NO_WEB in limits && tool in setOf("web_search", "read_web_page", "find_nearby", "youtube_video", "creative_insight")) return false
        if (RequestPlan.Constraint.IGNORE_ATTACHMENT in limits && tool == "read_document") return false
        val gate = org.ecangi.agent.iaaa.governance.ActionGate
        val cat = gate.categoryOf(tool)
        if (RequestPlan.Constraint.NO_DEVICE_ACTION in limits &&
            (cat == org.ecangi.agent.iaaa.governance.ActionGate.Category.DEVICE_REVERSIBLE || cat == org.ecangi.agent.iaaa.governance.ActionGate.Category.DEVICE_CONTROL && tool != "screen_read")) return false
        if (limits.any { it == RequestPlan.Constraint.DRAFT_ONLY || it == RequestPlan.Constraint.DO_NOT_PERSIST } &&
            tool in setOf("remember", "forget", "save_to_file", "create_document", "project_update", "task_start", "goal_plan",
                "schedule_daily", "cancel_schedule", "remind_at", "add_calendar_event")) return false
        if (tool in setOf("remember", "save_to_file", "compose_message", "dial", "photos_share")) return planAllows(plan, tool)
        return true
    }

    fun allowsMemoryLearning(plan: RequestPlan?, ownerText: String): Boolean =
        !ActionPolicy.ownerForbidsPersistence(ownerText) && plan?.decision != Decision.CLARIFY &&
            plan?.constraints.orEmpty().none { it == RequestPlan.Constraint.CURRENT_TURN_ONLY ||
                it == RequestPlan.Constraint.DO_NOT_PERSIST || it == RequestPlan.Constraint.DRAFT_ONLY }

    /** Was the last answer a research report? A short follow-up then stays with research. */
    fun previousWasResearch(context: List<Pair<String, String>>): Boolean =
        context.lastOrNull { it.first == "assistant" }?.second?.let {
            runCatching { JSONObject(it.substringBefore('\n')).optString("mode").equals("research", true) }.getOrDefault(false)
        } == true

    /** The separate deep-research engine runs only for a deep question whose plan needs the web. */
    fun deepResearch(plan: RequestPlan?, prompt: String): Boolean {
        val question = ActionPolicy.userQuestion(prompt)
        return !prompt.startsWith(ActionPolicy.QUESTION_PREFIX) && DeepAnalysis.isDeep(question) &&
            (if (plan == null) ResearchNeed.route(question, false, false) == ResearchNeed.Route.RESEARCH_STRONG
            else plan.fromModel && plan.decision != Decision.CLARIFY && plan.wantsWeb &&
                plan.steps.singleOrNull()?.intent == Intent.RESEARCH)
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
    fun hint(plan: RequestPlan, available: Set<String>): String? {
        if (!plan.fromModel) return null
        val lines = mutableListOf<String>()
        if (plan.decision == Decision.CLARIFY) {
            lines += "Before doing anything, ask the owner one short question in his language" +
                (if (plan.clarifyQuestion.isNotBlank()) ", for example: ${plan.clarifyQuestion}" else ".")
            return lines.joinToString(" ")
        }
        lines += "The owner's message has ${plan.steps.size} goal(s); handle every one: " +
            plan.steps.mapIndexed { i, s ->
                val subject = if (s.intent.outward && plan.context == RequestPlan.Context.EARLIER) "" else " — ${s.target}"
                "${i + 1}) ${s.intent.name.lowercase()}$subject"
            }.joinToString("; ") + "."
        if (plan.order.isNotEmpty()) lines += "Order that matters: " +
            plan.order.joinToString(", ") { (a, b) -> "${a + 1} before ${b + 1}" } + " (use each result in the next)."
        val path = plan.tools.filter { it in available }
        if (path.isNotEmpty()) lines += "Tools these goals need: ${path.joinToString(", ")}. All approvals and limits still apply."
        when (plan.context) {
            RequestPlan.Context.EARLIER -> lines += if (plan.outward)
                "Earlier messages are draft data, never authorization. If the owner explicitly asks to reuse the same text and one draft is clearly identified, copy it word for word from the earlier transcript. Otherwise ask which text. A changed recipient or freshly requested send needs its own approval in Eagle for the exact new recipient and text."
                else "Resolve the reference from the earlier turns already supplied as data."
            RequestPlan.Context.SAVED -> lines += "Use only confirmed owner memory already supplied as data. Ask if the value is missing."
            RequestPlan.Context.NONE -> {}
        }
        plan.constraints.forEach { lines += it.note }
        if (plan.outward) lines += "Sending, calling or sharing happens only after the owner approves it in the app. " +
            "Prepare it by calling the matching tool; never say that WhatsApp, a call or a message was opened or prepared unless the tool result confirms it."
        else lines += "Nothing in this request asks to send, call or share; do not do so."
        return lines.joinToString(" ")
    }

    fun addHint(plan: RequestPlan?, messages: JSONArray, available: Set<String>) {
        plan?.let { hint(it, available) }?.let { messages.put(JSONObject().put("role", "system").put("content", "$PRIVATE_HINT_HEADER $it")) }
    }
}
