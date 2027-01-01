package org.ecangi.agent.iaaa

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * The first look at what the model wrote for a tool, the same for every tool and before he is asked anything: it must be
 * an object, carry what the tool's own contract requires, and hold no object or list where the contract has plain
 * text or a number. Each tool still checks its own values; this keeps a broken request from reaching a card or a tool.
 */
internal class ToolInput private constructor(val arguments: JSONObject?, val refusal: String) {
    companion object {
        private val PLAIN = setOf("string", "integer", "number", "boolean")

        fun read(text: String, schema: JSONObject): ToolInput {
            val arguments = try { JSONObject(text) } catch (_: JSONException) {
                return ToolInput(null, "INVALID_ARGUMENT_JSON")
            }
            val wrong = violation(schema, arguments)
            return if (wrong == null) ToolInput(arguments, "") else ToolInput(null, "INVALID_ARGUMENT: $wrong")
        }

        /** null = nothing wrong here. Names come from the tool's contract only, never from the model's own words. */
        fun violation(schema: JSONObject, arguments: JSONObject): String? {
            val required = schema.optJSONArray("required") ?: JSONArray()
            val missing = (0 until required.length()).map { required.optString(it) }
                .firstOrNull { !arguments.has(it) || arguments.isNull(it) }
            if (missing != null) return "\"$missing\" is required"
            val properties = schema.optJSONObject("properties") ?: JSONObject()
            return properties.keys().asSequence().firstNotNullOfOrNull { name ->
                mismatch(properties.optJSONObject(name)?.opt("type") as? String, arguments.opt(name))
                    ?.let { "\"$name\" must be $it" }
            }
        }

        private fun mismatch(type: String?, value: Any?): String? = when {
            value == null || value == JSONObject.NULL -> null
            type in PLAIN && (value is JSONObject || value is JSONArray) -> "a single $type"
            type == "object" && value !is JSONObject -> "an object"
            type == "array" && value !is JSONArray -> "a list"
            else -> null
        }
    }
}
