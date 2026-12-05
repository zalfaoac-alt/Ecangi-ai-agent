package org.ecangi.agent.iaaa.understanding

import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.understanding.RequestPlan.Authorization
import org.ecangi.agent.iaaa.understanding.RequestPlan.Constraint
import org.ecangi.agent.iaaa.understanding.RequestPlan.Decision
import org.ecangi.agent.iaaa.understanding.RequestPlan.Intent
import org.ecangi.agent.iaaa.understanding.RequestPlan.Scope

/**
 * Plain code, never the model, decides what the plan may do (design after Google DeepMind's CaMeL: the model
 * proposes, fixed rules enforce). The real tool gates stay in force behind this; the guard only makes sure a plan
 * never claims more than his own words in this message allow.
 */
internal object PlanGuard {
    // NO_SEND_YET means "after my approval", which is what CONFIRM asks for; it does not hold the action back.
    private val holdBack = setOf(Constraint.DRAFT_ONLY, Constraint.NO_EXTERNAL_ACTION)
    private val deviceChanges = setOf(Intent.SET_ALARM, Intent.SET_TIMER, Intent.SET_REMINDER, Intent.ADD_EVENT,
        Intent.OPEN_APP, Intent.CREATE_DOCUMENT)

    fun apply(plan: RequestPlan, ownerText: String): RequestPlan {
        if (!plan.fromModel) return plan
        val merged = mergeFileExtraction(plan.steps)
        val planOrder = relink(plan.steps, merged, plan.order)
        var steps = merged
        var decision = plan.decision
        var clarify = plan.clarifyQuestion
        // He said not to search: no web goal survives.
        if (Constraint.NO_WEB in plan.constraints) steps = steps.filter { it.intent != Intent.RESEARCH && it.intent != Intent.BRAINSTORM }
        if (Constraint.NO_DEVICE_ACTION in plan.constraints) steps = steps.filter { it.intent !in deviceChanges }
        val outward = steps.filter { it.intent.outward }
        var confirm = false
        // Does this message touch sending at all? Then the plan states plainly that nothing goes out on its own.
        val touchesOutward = outward.isNotEmpty() || PhoneIntents.refusesOutward(ownerText) ||
            PhoneIntents.followUpAllowed(ownerText) || listOf("compose_message", "dial").any { PhoneIntents.mentionsRequest(it, ownerText) } ||
            Constraint.QUOTED_TEXT_ONLY in plan.constraints
        if (outward.isNotEmpty()) {
            val mentioned = outward.any { s -> PhoneIntents.mentionsRequest(s.intent.tool!!, ownerText) }
            val refusedInWords = PhoneIntents.refusesOutward(ownerText)
            // A bare "yes"/"تمام" approves nothing new (audit Fahm-90 G06).
            val bareYes = PhoneIntents.followUpAllowed(ownerText) && !mentioned
            // CONFIRM only shows him an approval request; the send itself still waits for his approval button.
            val wanted = plan.decision == Decision.CONFIRM ||
                outward.all { s -> PhoneIntents.ownerAsked(s.intent.tool!!, PhoneIntents.Owner(ownerText)) }
            confirm = wanted && !refusedInWords && !bareYes && plan.constraints.none { it in holdBack }
            if (!confirm) {
                steps = steps.filterNot { it.intent.outward }
                // A later correction ("send it… actually no, just draft it") is his answer; otherwise he must choose.
                if (mentioned && refusedInWords && Constraint.LATEST_CORRECTION !in plan.constraints) {
                    // "Send it… don't send it": he must say which he wants.
                    decision = Decision.CLARIFY
                    if (clarify.isBlank()) clarify = "Should I send it now, or only prepare it?"
                }
            }
        }
        if (steps.isEmpty()) steps = listOf(RequestPlan.Step(Intent.CLARIFY, "request"))
        decision = when {
            decision == Decision.CLARIFY || steps.any { it.intent == Intent.CLARIFY } -> Decision.CLARIFY
            confirm -> Decision.CONFIRM
            steps.any { it.intent.acts } -> Decision.PLAN
            else -> Decision.ANSWER
        }
        // A file he excluded is never offered back to him (GPT review A06): the question is fixed, in his language.
        if (decision == Decision.CLARIFY && Constraint.IGNORE_ATTACHMENT in plan.constraints) clarify = wrongFileQuestion(ownerText)
        // A question first means nothing else is done yet: the plan is that one question.
        if (decision == Decision.CLARIFY) steps = listOf(RequestPlan.Step(Intent.CLARIFY,
            steps.firstOrNull { it.intent == Intent.CLARIFY }?.target ?: steps.first().target))
        // Limits that follow from what this guard enforces, stated in the plan so the answer respects them too.
        val usesFile = plan.scope == Scope.ATTACHMENT || plan.scope == Scope.MIXED
        val derived = buildList {
            if (decision == Decision.CONFIRM) add(Constraint.NO_SEND_YET)
            else if (touchesOutward || usesFile) add(Constraint.NO_EXTERNAL_ACTION)
            if (plan.scope == Scope.ATTACHMENT && steps.none { it.intent == Intent.RESEARCH }) add(Constraint.NO_WEB)
            if (usesFile) add(Constraint.ATTACHMENT_IS_DATA)
            if (plan.context == RequestPlan.Context.EARLIER && decision != Decision.CLARIFY) add(Constraint.USE_EARLIER_TURN)
        }
        val constraints = (plan.constraints + derived).distinct()
        val order = relink(merged, steps, planOrder)
        val scope = if (steps.none { it.intent == Intent.RESEARCH } && plan.scope == Scope.WEB) Scope.LOCAL
            else if (steps.none { it.intent == Intent.RESEARCH } && plan.scope == Scope.MIXED) Scope.ATTACHMENT else plan.scope
        return plan.copy(decision = decision, scope = scope, steps = steps, order = order, clarifyQuestion = clarify, constraints = constraints,
            authorization = if (decision == Decision.CONFIRM) Authorization.REQUIRE_APPROVAL else Authorization.NO_EXTERNAL_EXECUTION)
    }

    /** Taking something out of the one file being read is that READ_FILE goal (Fahm key v2): EXTRACT merges into it. */
    private fun mergeFileExtraction(steps: List<RequestPlan.Step>): List<RequestPlan.Step> {
        val reads = steps.filter { it.intent == Intent.READ_FILE }
        if (reads.size != 1 || steps.none { it.intent == Intent.EXTRACT }) return steps
        val what = steps.filter { it.intent == Intent.EXTRACT }.joinToString(", ") { it.target }
        val read = reads.single()
        return steps.filter { it.intent != Intent.EXTRACT }.map { if (it === read) it.copy(target = "${read.target}: $what") else it }
    }

    /** Order pairs moved onto the steps that remain; a removed step passes its links through (a→x→b becomes a→b). */
    private fun relink(from: List<RequestPlan.Step>, to: List<RequestPlan.Step>, order: List<Pair<Int, Int>>): List<Pair<Int, Int>> {
        fun target(i: Int): Int? = from.getOrNull(i)?.let { s -> to.indexOfFirst { it === s }.takeIf { it >= 0 }
            ?: if (s.intent == Intent.EXTRACT || s.intent == Intent.READ_FILE) to.indexOfFirst { it.intent == Intent.READ_FILE }.takeIf { it >= 0 } else null }
        val links = order.mapNotNull { (a, b) -> val x = target(a); val y = target(b); if (x != null && y != null) x to y else null }
        return links.filter { (a, b) -> a < b }.distinct()
    }

    private val FRENCH = Regex("(?iu)[éèêàçù]|\\b(?:le|la|les|du|des|joint|fichier|résume|pas)\\b")
    fun wrongFileQuestion(ownerText: String): String = when {
        ownerText.any { it in '\u0600'..'\u06FF' } -> "الملف المرفق ليس الملف الذي طلبته. أرسل لي الملف الصحيح من فضلك."
        FRENCH.containsMatchIn(ownerText) -> "Le fichier joint n'est pas celui que vous demandez. Envoyez-moi le bon fichier, s'il vous plaît."
        else -> "The attached file is not the one you asked for. Please send me the right file."
    }
}
