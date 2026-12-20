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
        "title", "default", "minimum", "maximum", "minLength", "maxLength", "minItems", "maxItems", "format", "examples",
        "\$schema", "const")

    /** Canonical schema text when it is small, shallow and fully understood; otherwise null. */
    fun bounded(schema: JSONObject): String? {
        val text = McpToolDescriptor.canonical(schema)
        if (text.length > MAX_CHARS || !understood(schema, 0, intArrayOf(0))) return null
        return text
    }

    private fun understood(node: Any?, depth: Int, count: IntArray): Boolean {
        if (depth > MAX_DEPTH || ++count[0] > MAX_NODES) return false
        if (node !is JSONObject) return false
        if (node.keys().asSequence().any { it !in KNOWN }) return false
        node.optJSONObject("properties")?.let { p ->
            if (!p.keys().asSequence().all { understood(p.opt(it), depth + 1, count) }) return false
        }
        if (node.has("properties") && node.optJSONObject("properties") == null) return false
        node.opt("items")?.let { if (!understood(it, depth + 1, count)) return false }
        val additional = node.opt("additionalProperties")
        if (additional != null && additional !is Boolean) return false
        return true
    }

    /** null = valid; otherwise a short reason. [schema] must be text produced by [bounded]. */
    fun violation(schemaText: String?, arguments: JSONObject): String? {
        val schema = schemaText?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return "SCHEMA_UNAVAILABLE"
        return check(schema, arguments, "arguments")
    }

    private fun check(schema: JSONObject, value: Any?, path: String): String? {
        schema.opt("type")?.let { t ->
            val ok = when (t) {
                "object" -> value is JSONObject
                "array" -> value is JSONArray
                "string" -> value is String
                "boolean" -> value is Boolean
                "integer" -> value is Int || value is Long
                "number" -> value is Number
                "null" -> value == JSONObject.NULL
                else -> return "$path:type"
            }
            if (!ok) return "$path:type"
        }
        schema.optJSONArray("enum")?.let { e ->
            if ((0 until e.length()).none { sameValue(e.opt(it), value) }) return "$path:enum"
        }
        if (schema.has("const") && !sameValue(schema.opt("const"), value)) return "$path:const"
        if (value is String) {
            if (schema.has("maxLength") && value.length > schema.optInt("maxLength")) return "$path:maxLength"
            if (schema.has("minLength") && value.length < schema.optInt("minLength")) return "$path:minLength"
        }
        if (value is Number) {
            if (schema.has("maximum") && value.toDouble() > schema.optDouble("maximum")) return "$path:maximum"
            if (schema.has("minimum") && value.toDouble() < schema.optDouble("minimum")) return "$path:minimum"
        }
        if (value is JSONObject) return checkObject(schema, value, path)
        if (value is JSONArray) {
            if (schema.has("maxItems") && value.length() > schema.optInt("maxItems")) return "$path:maxItems"
            if (schema.has("minItems") && value.length() < schema.optInt("minItems")) return "$path:minItems"
            val items = schema.optJSONObject("items") ?: return null
            for (i in 0 until value.length()) check(items, value.opt(i), "$path[$i]")?.let { return it }
        }
        return null
    }

    private fun checkObject(schema: JSONObject, value: JSONObject, path: String): String? {
        val props = schema.optJSONObject("properties") ?: JSONObject()
        schema.optJSONArray("required")?.let { r ->
            for (i in 0 until r.length()) if (!value.has(r.optString(i))) return "$path.${r.optString(i)}:required"
        }
        for (key in value.keys()) {
            val sub = props.optJSONObject(key)
            if (sub == null) {
                if (schema.opt("additionalProperties") == false) return "$path.$key:unexpected"
            } else check(sub, value.opt(key), "$path.$key")?.let { return it }
        }
        return null
    }

    private fun sameValue(a: Any?, b: Any?): Boolean =
        if (a is Number && b is Number) a.toDouble() == b.toDouble() else a == b
}
