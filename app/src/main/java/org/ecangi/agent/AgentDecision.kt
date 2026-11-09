package org.ecangi.agent

import com.google.gson.JsonObject
import com.google.gson.JsonParser

data class AgentDecision(
    val type: String,
    val tool: String? = null,
    val arguments: JsonObject? = null,
    val answer: String? = null
) {
    companion object {
        fun parse(raw: String): AgentDecision {
            val root = JsonParser.parseString(raw)
            require(root.isJsonObject) { "Decision must be a JSON object" }
            val obj = root.asJsonObject
            val type = obj.get("type")
            require(type != null && type.isJsonPrimitive && type.asJsonPrimitive.isString)
            return when (type.asString) {
                "final" -> {
                    require(obj.keySet() == setOf("type", "answer"))
                    val answer = obj.get("answer")
                    require(answer != null && answer.isJsonPrimitive && answer.asJsonPrimitive.isString && answer.asString.isNotBlank())
                    AgentDecision("final", answer = answer.asString)
                }
                "tool" -> {
                    require(obj.keySet() == setOf("type", "tool", "arguments"))
                    val tool = obj.get("tool")
                    val args = obj.get("arguments")
                    require(tool != null && tool.isJsonPrimitive && tool.asJsonPrimitive.isString)
                    require(tool.asString in setOf("clock", "notes_read", "notes_save", "task_query", "arithmetic", "send_sms", "make_call", "web_search", "save_memory", "read_memory", "open_app", "set_alarm"))
                    require(args != null && args.isJsonObject)
                    AgentDecision("tool", tool = tool.asString, arguments = args.asJsonObject)
                }
                else -> error("Unsupported decision type")
            }
        }
    }
}
