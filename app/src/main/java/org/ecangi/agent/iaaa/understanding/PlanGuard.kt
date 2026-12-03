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
    private val holdBack = setOf(Constraint.DRAFT_ONLY, Constraint.NO_SEND_YET, Constraint.NO_EXTERNAL_ACTION)
    private val deviceChanges = setOf(Intent.SET_ALARM, Intent.SET_TIMER, Intent.SET_REMINDER, Intent.ADD_EVENT,
        Intent.OPEN_APP, Intent.CREATE_DOCUMENT)

    fun apply(plan: RequestPlan, ownerText: String): RequestPlan {
        if (!plan.fromModel) return plan
        var steps = plan.steps
        var decision = plan.decision
        var clarify = plan.clarifyQuestion
        // He said not to search: no web goal survives.
        if (Constraint.NO_WEB in plan.constraints) steps = steps.filter { it.intent != Intent.RESEARCH }
        if (Constraint.NO_DEVICE_ACTION in plan.constraints) steps = steps.filter { it.intent !in deviceChanges }
        val outward = steps.filter { it.intent.outward }
        var confirm = false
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
        // A question first means nothing else is done yet: the plan is that one question.
        if (decision == Decision.CLARIFY) steps = listOf(RequestPlan.Step(Intent.CLARIFY,
            steps.firstOrNull { it.intent == Intent.CLARIFY }?.target ?: steps.first().target))
        val kept = plan.steps.indices.filter { plan.steps[it] in steps }
        val order = plan.order.mapNotNull { (a, b) ->
            val x = kept.indexOf(a); val y = kept.indexOf(b); if (x >= 0 && y >= 0) x to y else null }
        val scope = if (steps.none { it.intent == Intent.RESEARCH } && plan.scope == Scope.WEB) Scope.LOCAL
            else if (steps.none { it.intent == Intent.RESEARCH } && plan.scope == Scope.MIXED) Scope.ATTACHMENT else plan.scope
        return plan.copy(decision = decision, scope = scope, steps = steps, order = order, clarifyQuestion = clarify,
            authorization = if (decision == Decision.CONFIRM) Authorization.REQUIRE_APPROVAL else Authorization.NO_EXTERNAL_EXECUTION)
    }
}
