package org.ecangi.agent

import com.google.gson.JsonObject

data class AgentDecision(
    val type: String,
    val tool: String? = null,
    val arguments: JsonObject? = null,
    val answer: String? = null
) {
    companion object {
        fun parse(raw: String): AgentDecision {
            val obj = CentralResponseParser.validateDecision(raw)
                ?: throw IllegalArgumentException("Invalid agent decision contract")
            return when (obj.get("type").asString) {
                "final" -> AgentDecision("final", answer = obj.get("answer").asString)
                "tool" -> AgentDecision("tool", tool = obj.get("tool").asString,
                    arguments = obj.getAsJsonObject("arguments"))
                else -> throw IllegalArgumentException("Unsupported decision type")
            }
        }
    }
}
