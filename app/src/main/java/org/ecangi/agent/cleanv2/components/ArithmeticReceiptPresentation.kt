package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.execution.ExecutionStore
import org.ecangi.agent.iaaa.execution.StepVerifier
import org.json.JSONObject

/** Render the verified persisted execution, not the model-provided title or claimed goal. */
internal fun verifiedArithmeticEquation(step: ExecutionStore.Step): String? {
    if (step.tool != "arithmetic" || step.state != ExecutionStore.StepState.DONE || step.verified != true) return null
    return runCatching {
        val arguments = JSONObject(step.args)
        val operation = arguments.get("operation") as? String ?: return null
        val a = arguments.get("a") as? Number ?: return null
        val b = arguments.get("b") as? Number ?: return null
        val receipt = JSONObject(step.output)
        val result = receipt.get("result") as? Number ?: return null
        val identity = listOf("operation", "a", "b")
        // The C5 producer can include an identity. Never display an equation for a contradictory envelope.
        if (identity.any(receipt::has) &&
            (receipt.opt("operation") != operation || receipt.opt("a") !is Number || receipt.opt("b") !is Number ||
                receipt.getDouble("a") != a.toDouble() || receipt.getDouble("b") != b.toDouble())
        ) return null
        if (!StepVerifier.verify(step.tool, true, step.output, arguments).verified) return null
        val sign = when (operation) {
            "add" -> "+"
            "subtract" -> "−"
            "multiply" -> "×"
            "divide" -> "÷"
            else -> return null
        }
        "$a $sign $b = $result"
    }.getOrNull()
}
