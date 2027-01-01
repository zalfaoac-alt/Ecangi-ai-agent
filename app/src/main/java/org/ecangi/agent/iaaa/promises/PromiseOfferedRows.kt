package org.ecangi.agent.iaaa.promises

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Checks only the model reply's schema; it does not establish a promise's meaning. */
internal object PromiseOfferedRows {
    private val rowKeys = setOf("sourceMessageId", "what", "due", "evidenceQuote")
    data class Offered(
        val sourceId: String, val description: String, val evidence: String, val due: String?
    )

    fun parse(output: String): List<Offered> {
        val response = try {
            Json.parseToJsonElement(output) as? JsonObject
        } catch (_: SerializationException) {
            throw IllegalArgumentException("Invalid promise extraction JSON")
        }
        require(response != null && response.keys == setOf("promises")) { "Invalid promise extraction result" }
        val rows = requireNotNull(response["promises"] as? JsonArray) { "Invalid promises array" }
        return rows.map { entry ->
            val row = requireNotNull(entry as? JsonObject) { "Invalid promise row" }
            require(row.keys == rowKeys) { "Invalid promise fields" }
            Offered(row.requiredString("sourceMessageId"), row.requiredString("what"),
                row.requiredString("evidenceQuote"), if (row["due"] == JsonNull) null else row.requiredString("due"))
        }
    }

    private fun JsonObject.requiredString(key: String): String {
        val value = this[key] as? JsonPrimitive
        require(value != null && value.isString) { "Invalid promise field type: $key" }
        return value.content
    }

}
