package org.ecangi.agent.iaaa

import org.json.JSONObject

/** Deterministic, limited arithmetic tool. No eval, reflection or network. */
class ArithmeticNativeTool : NativeTool {
    override val definition = ToolDefinition("arithmetic", "Perform one arithmetic operation on two numbers",
        JSONObject("""{"type":"object","properties":{"operation":{"type":"string","enum":["add","subtract","multiply","divide"]},"a":{"type":"number"},"b":{"type":"number"}},"required":["operation","a","b"],"additionalProperties":false}"""))
    override suspend fun execute(arguments: JSONObject): String {
        require(arguments.length() == 3 && arguments.has("operation") && arguments.has("a") && arguments.has("b"))
        val a = arguments.getDouble("a")
        val b = arguments.getDouble("b")
        require(a.isFinite() && b.isFinite())
        val value = when (arguments.getString("operation")) {
            "add" -> a + b
            "subtract" -> a - b
            "multiply" -> a * b
            "divide" -> { require(b != 0.0); a / b }
            else -> error("Unsupported arithmetic operation")
        }
        require(value.isFinite())
        // C5 Batch 3 (B): the receipt names its operation and operands, so a result is bound to what was computed.
        return JSONObject().put("operation", arguments.getString("operation")).put("a", a).put("b", b)
            .put("result", value).toString()
    }
}
