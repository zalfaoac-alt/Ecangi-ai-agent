package org.ecangi.agent.iaaa.mcp

import org.json.JSONObject

/**
 * The one field of a failed receipt that says "this call changed nothing". Written only from what Eagle did itself,
 * never from a server's status or text. Without it a failure proves nothing and no other tool may repeat the step.
 */
internal object EffectProof {
    const val FIELD = "effect_proof"
    const val NOT_DISPATCHED = "NOT_DISPATCHED"
    const val READ_ONLY = "READ_ONLY"

    fun add(receipt: String, proof: String?): String =
        if (proof == null) receipt else JSONObject(receipt).put(FIELD, proof).toString()

    fun holds(receipt: JSONObject?): Boolean = receipt?.opt(FIELD) in setOf(NOT_DISPATCHED, READ_ONLY)
}
