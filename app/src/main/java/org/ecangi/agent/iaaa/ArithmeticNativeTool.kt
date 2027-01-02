package org.ecangi.agent.iaaa

import org.json.JSONObject
import java.math.BigDecimal

/** Deterministic, limited arithmetic tool. No eval, reflection or network. */
class ArithmeticNativeTool : NativeTool {
    override val definition = ToolDefinition("arithmetic", "Perform one exact arithmetic operation on two numbers. Use it for every ratio, difference, percentage or conversion you state; never calculate in your head.",
        JSONObject("""{"type":"object","properties":{"operation":{"type":"string","enum":["add","subtract","multiply","divide"]},"a":{"type":"number"},"b":{"type":"number"}},"required":["operation","a","b"],"additionalProperties":false}"""))
    override suspend fun execute(arguments: JSONObject): String {
        require(arguments.length() == 3 && arguments.has("operation") && arguments.has("a") && arguments.has("b"))
        val left = requireNotNull(decimalOperand(arguments.opt("a"))) { "a exceeds supported numeric precision" }
        val right = requireNotNull(decimalOperand(arguments.opt("b"))) { "b exceeds supported numeric precision" }
        val a = left.toDouble()
        val b = right.toDouble()
        val value = when (arguments.getString("operation")) {
            "add" -> a + b
            "subtract" -> a - b
            "multiply" -> a * b
            "divide" -> { require(b != 0.0); a / b }
            else -> error("Unsupported arithmetic operation")
        }
        require(value.isFinite())
        require(integerResultMatches(arguments.getString("operation"), left, right, BigDecimal.valueOf(value))) {
            "Exact integer result exceeds supported arithmetic precision"
        }
        // C5 Batch 3 (B): the receipt names its operation and operands, so a result is bound to what was computed.
        return JSONObject().put("operation", arguments.getString("operation")).put("a", a).put("b", b)
            .put("result", value).toString()
    }
}

/** A result that names another operation or other numbers than the step asked for is not that step's result. */
internal fun arithmeticAnswers(receipt: JSONObject, arguments: JSONObject?): Boolean = arguments == null ||
    (!receipt.has("operation") || receipt.opt("operation") == arguments.opt("operation")) &&
    listOf("a", "b").all { name ->
        !receipt.has(name) || (receipt.opt(name) as? Number)?.toDouble() == (arguments.opt(name) as? Number)?.toDouble()
    }

/** JSON numbers must round-trip through the native calculator's declared Double representation. */
internal fun decimalOperand(value: Any?): BigDecimal? {
    val n = value as? Number ?: return null
    val d = n.toDouble()
    return if (!d.isFinite()) null else n.toString().toBigDecimalOrNull()
        ?.takeIf { it.compareTo(BigDecimal.valueOf(d)) == 0 }
}

/**
 * Integer addition, subtraction and multiplication must not silently lose exact bits. Fractions retain Double
 * semantics.
 */
internal fun integerResultMatches(op: String, a: BigDecimal, b: BigDecimal, result: BigDecimal): Boolean {
    if (a.stripTrailingZeros().scale() > 0 || b.stripTrailingZeros().scale() > 0) return true
    val exact = when (op) {
        "add" -> a + b
        "subtract" -> a - b
        "multiply" -> a * b
        else -> null
    }
    return exact == null || exact.compareTo(result) == 0
}
