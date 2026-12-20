package org.ecangi.agent.iaaa.mcp

import org.json.JSONArray
import org.json.JSONObject

/**
 * A small, bounded check of tool arguments against the tool's own input schema, before anything is sent. It understands
 * type, required, properties, additionalProperties=false, enum and items; a schema keyword it does not understand makes
 * the schema "not checkable" and the tool is refused, never guessed. Remote references ($ref) are never followed.
 */
internal object McpSchema {
    const val MAX_CHARS = 6_000
    const val MAX_DEPTH = 6
    const val MAX_NODES = 200
    private val KNOWN = setOf("type", "properties", "required", "additionalProperties", "enum", "items", "description",
        "title", "default", "minimum", "maximum", "minLength", "maxLength", "minItems", "maxItems", "format",
            "examples",
        "\$schema", "const")

    /** Canonical schema text when it is small, shallow and fully understood; otherwise null. */
    fun bounded(schema: JSONObject): String? {
        val text = McpToolDescriptor.canonical(schema)
        if (text.length > MAX_CHARS || !understood(schema, 0, intArrayOf(0))) return null
        return text
    }

    private fun understood(node: Any?, depth: Int, count: IntArray): Boolean {
        val within = depth <= MAX_DEPTH && ++count[0] <= MAX_NODES
        return within && node is JSONObject && node.keys().asSequence().all { it in KNOWN } &&
            propertiesUnderstood(node, depth, count) &&
            (node.opt("items")?.let { understood(it, depth + 1, count) } ?: true) &&
            node.opt("additionalProperties").let { it == null || it is Boolean }
    }

    private fun propertiesUnderstood(node: JSONObject, depth: Int, count: IntArray): Boolean {
        val props = node.optJSONObject("properties")
        return if (props == null) !node.has("properties")
        else props.keys().asSequence().all { understood(props.opt(it), depth + 1, count) }
    }

    /** null = valid; otherwise a short reason. [schemaText] must be text produced by [bounded]. */
    fun violation(schemaText: String?, arguments: JSONObject): String? {
        val schema = schemaText?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return "SCHEMA_UNAVAILABLE"
        return check(schema, arguments, "arguments")
    }

    private fun check(schema: JSONObject, value: Any?, path: String): String? =
        typeViolation(schema, value, path) ?: choiceViolation(schema, value, path)
            ?: stringViolation(schema, value, path) ?: numberViolation(schema, value, path)
            ?: when (value) {
                is JSONObject -> checkObject(schema, value, path)
                is JSONArray -> checkArray(schema, value, path)
                else -> null
            }

    private fun typeViolation(schema: JSONObject, value: Any?, path: String): String? {
        val type = schema.opt("type") ?: return null
        val ok = when (type) {
            "object" -> value is JSONObject
            "array" -> value is JSONArray
            "string" -> value is String
            "boolean" -> value is Boolean
            "integer" -> value is Int || value is Long
            "number" -> value is Number
            "null" -> value == JSONObject.NULL
            else -> false
        }
        return if (ok) null else "$path:type"
    }

    private fun choiceViolation(schema: JSONObject, value: Any?, path: String): String? {
        val options = schema.optJSONArray("enum")
        val inEnum = options == null || (0 until options.length()).any { sameValue(options.opt(it), value) }
        val constOk = !schema.has("const") || sameValue(schema.opt("const"), value)
        return when { !inEnum -> "$path:enum"; !constOk -> "$path:const"; else -> null }
    }

    private fun stringViolation(schema: JSONObject, value: Any?, path: String): String? {
        val text = value as? String ?: return null
        return when {
            schema.has("maxLength") && text.length > schema.optInt("maxLength") -> "$path:maxLength"
            schema.has("minLength") && text.length < schema.optInt("minLength") -> "$path:minLength"
            else -> null
        }
    }

    private fun numberViolation(schema: JSONObject, value: Any?, path: String): String? {
        val n = (value as? Number)?.toDouble() ?: return null
        return when {
            schema.has("maximum") && n > schema.optDouble("maximum") -> "$path:maximum"
            schema.has("minimum") && n < schema.optDouble("minimum") -> "$path:minimum"
            else -> null
        }
    }

    private fun checkArray(schema: JSONObject, value: JSONArray, path: String): String? {
        val count = when {
            schema.has("maxItems") && value.length() > schema.optInt("maxItems") -> "maxItems"
            schema.has("minItems") && value.length() < schema.optInt("minItems") -> "minItems"
            else -> null
        }
        val items = schema.optJSONObject("items")
        return count?.let { "$path:$it" } ?: items?.let { sub ->
            (0 until value.length()).firstNotNullOfOrNull { i -> check(sub, value.opt(i), "$path[$i]") }
        }
    }

    private fun checkObject(schema: JSONObject, value: JSONObject, path: String): String? {
        val props = schema.optJSONObject("properties") ?: JSONObject()
        val required = schema.optJSONArray("required")
        val missing = required?.let { r ->
            (0 until r.length()).map { r.optString(it) }.firstOrNull { !value.has(it) }?.let { "$path.$it:required" }
        }
        return missing ?: value.keys().asSequence().firstNotNullOfOrNull { key ->
            val sub = props.optJSONObject(key)
            when {
                sub != null -> check(sub, value.opt(key), "$path.$key")
                schema.opt("additionalProperties") == false -> "$path.$key:unexpected"
                else -> null
            }
        }
    }

    private fun sameValue(a: Any?, b: Any?): Boolean =
        if (a is Number && b is Number) a.toDouble() == b.toDouble() else a == b
}
