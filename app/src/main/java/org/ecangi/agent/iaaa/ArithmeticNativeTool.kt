package org.ecangi.agent.iaaa

import org.json.JSONObject

/** Deterministic, limited arithmetic tool. No eval, reflection or network. */
class ArithmeticNativeTool : NativeTool {
    override val definition = ToolDefinition("arithmetic", "Perform one arithmetic operation on two finite numbers within the safe magnitude 9007199254740991",
        JSONObject("""{"type":"object","properties":{"operation":{"type":"string","enum":["add","subtract","multiply","divide"]},"a":{"type":"number"},"b":{"type":"number"}},"required":["operation","a","b"],"additionalProperties":false}"""))
    override suspend fun execute(arguments: JSONObject): String =
        JSONObject().put("result", compute(arguments)).toString()

    companion object {
        // IEEE-754 binary64 has 53 bits of precision. Beyond this range, distinct
        // neighboring integers can collapse to the same Double and receipt.
        private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991.0

        private fun isSafeMagnitude(value: Double): Boolean =
            value.isFinite() && value in -MAX_SAFE_INTEGER..MAX_SAFE_INTEGER

        internal fun compute(arguments: JSONObject): Double {
            require(arguments.length() == 3 && arguments.has("operation") && arguments.has("a") && arguments.has("b"))
            val a = arguments.getDouble("a")
            val b = arguments.getDouble("b")
            require(isSafeMagnitude(a) && isSafeMagnitude(b)) { "Arithmetic operand outside safe Double magnitude" }
            val value = when (arguments.getString("operation")) {
                "add" -> a + b
                "subtract" -> a - b
                "multiply" -> a * b
                "divide" -> { require(b != 0.0); a / b }
                else -> error("Unsupported arithmetic operation")
            }
            require(isSafeMagnitude(value)) { "Arithmetic result outside safe Double magnitude" }
            return value
        }
    }
}
