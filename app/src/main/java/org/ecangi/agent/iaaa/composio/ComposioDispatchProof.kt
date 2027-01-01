package org.ecangi.agent.iaaa.composio

import org.ecangi.agent.iaaa.mcp.EffectProof

/** How far one external action got, kept by Eagle itself. A provider's status never moves it back. */
internal class ComposioDispatchProof {
    private var read = false
    private var staged = false
    var sent = false
        private set

    fun reviewed(review: ComposioClient.Reviewed) {
        read = review.tier == ComposioGate.Tier.READ_ONLY && !review.showsChargeWarning
    }

    /** Something was uploaded on the way to the action: no longer "nothing happened". */
    fun staging() { staged = true }

    fun sending() { sent = true }

    /**
     * An action that was sent and failed is unknown, whatever the HTTP status or the provider says: "failed" is its word,
     * not proof that nothing happened. (With a charge its word is shown, and the turn stays unresolved because of the charge.)
     */
    fun status(e: ComposioFailure): String = if (sent && !read && e.charge == null) "OUTCOME_UNKNOWN" else e.outcome ?: when {
        !sent -> "blocked"
        read && e.code !in setOf(ComposioError.NETWORK, ComposioError.PROVIDER) -> "blocked"
        else -> "OUTCOME_UNKNOWN"
    }

    /** null = nothing is proven. A charge or an unresolved turn cancels any proof. */
    fun proof(charged: Boolean, unresolved: Boolean): String? = when {
        charged || unresolved || staged -> null
        !sent -> EffectProof.NOT_DISPATCHED
        read -> EffectProof.READ_ONLY
        else -> null
    }
}
