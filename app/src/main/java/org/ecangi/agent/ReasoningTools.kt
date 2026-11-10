package org.ecangi.agent

import android.content.Context
import org.json.JSONObject
import kotlinx.coroutines.flow.first
import java.math.BigDecimal
import java.math.MathContext

/** Read-only tools. Existing deterministic actions and persistence are unchanged. */
class TaskQueryTool(private val context: Context) : LocalAgentTool {
    override val name = "task_query"
    override val description = "Read local task states; input JSON {limit:1..30}. Never changes tasks."
    override suspend fun run(input: String): String {
        val args = JSONObject(input)
        val limit = args.optInt("limit", 10).coerceIn(1, 30)
        val tasks = PersistentTaskEngine(context).list().first().takeLast(limit)
        return org.json.JSONArray().apply {
            tasks.forEach { put(JSONObject().put("id", it.id).put("state", it.state.name)
                .put("request", it.request.take(300)).put("updatedAt", it.updatedAt)) }
        }.toString()
    }
}

class ArithmeticTool : LocalAgentTool {
    override val name = "arithmetic"
    override val description = "Calculate decimal arithmetic; JSON {operation:add|subtract|multiply|divide,a:number,b:number}."
    override suspend fun run(input: String): String {
        val args = JSONObject(input)
        val a = BigDecimal(args.get("a").toString())
        val b = BigDecimal(args.get("b").toString())
        val result = when (args.getString("operation")) {
            "add" -> a.add(b)
            "subtract" -> a.subtract(b)
            "multiply" -> a.multiply(b)
            "divide" -> a.divide(b, MathContext.DECIMAL64)
            else -> error("Unsupported operation")
        }
        return JSONObject().put("result", result.stripTrailingZeros().toPlainString()).toString()
    }
}
