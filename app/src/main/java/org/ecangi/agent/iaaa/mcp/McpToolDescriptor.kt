package org.ecangi.agent.iaaa.mcp

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** One tool a server offers. Everything here is the server's CLAIM: untrusted until Eagle has tested it. */
internal data class McpToolDescriptor(
    val serverId: String,
    val name: String,
    val description: String,
    val inputSchema: JSONObject,
    /** MCP annotations as claimed; null = the server said nothing (the protocol's defaults are the worst case). */
    val readOnlyHint: Boolean?,
    val destructiveHint: Boolean?
) {
    /** The names of the fields the tool takes (top level), for the financial check. */
    val inputNames: String get() = inputSchema.optJSONObject("properties")?.keys()?.asSequence()?.take(40)?.joinToString(" ").orEmpty()

    val key: String get() = "$serverId/$name"

    /** Changes when the tool's contract changes: name, input schema or the effect claims. */
    val contractHash: String get() = sha256(canonical(JSONObject().put("name", name).put("schema", inputSchema)
        .put("description", description)
        .put("readOnly", readOnlyHint ?: JSONObject.NULL).put("destructive", destructiveHint ?: JSONObject.NULL)))

    /** The schema as canonical text for storage and for the model, or null when it is beyond the checkable bounds. */
    val schemaText: String? get() = McpSchema.bounded(inputSchema)

    /** Descriptions are hashed on their own: they steer the model, so a silent edit is also drift. */
    val descriptionHash: String get() = sha256(description)

    companion object {
        fun parse(serverId: String, json: JSONObject): McpToolDescriptor? {
            val name = json.optString("name")
            val annotations = json.optJSONObject("annotations")
            // A schema that is present but not an object is an unknown shape: the tool is not usable, not defaulted.
            val schema = if (json.has("inputSchema")) json.optJSONObject("inputSchema")
                else JSONObject().put("type", "object")
            if (!NAME.matches(name) || schema == null || tooDeep(schema, MAX_DEPTH)) return null
            return McpToolDescriptor(serverId, name, json.optString("description").take(DESCRIPTION_CHARS), schema,
                annotations?.takeIf { it.has("readOnlyHint") }?.optBoolean("readOnlyHint"),
                annotations?.takeIf { it.has("destructiveHint") }?.optBoolean("destructiveHint"))
        }

        /** A server decides how deep its description goes; one no real tool needs would exhaust the stack here. */
        private fun tooDeep(value: Any?, left: Int): Boolean = when (value) {
            is JSONObject -> left == 0 || value.keys().asSequence().any { tooDeep(value.opt(it), left - 1) }
            is JSONArray -> left == 0 || (0 until value.length()).any { tooDeep(value.opt(it), left - 1) }
            else -> false
        }

        private const val MAX_DEPTH = 64
        private val NAME = Regex("[A-Za-z0-9_.-]{1,64}")
        private const val DESCRIPTION_CHARS = 2_000

        /** Stable text for any JSON value: object keys sorted, array order kept. */
        fun canonical(value: Any?): String = when (value) {
            is JSONObject -> value.keys().asSequence().sorted().joinToString(",", "{", "}") {
                JSONObject.quote(it) + ":" + canonical(value.opt(it)) }
            is JSONArray -> (0 until value.length()).joinToString(",", "[", "]") { canonical(value.opt(it)) }
            is String -> JSONObject.quote(value)
            JSONObject.NULL, null -> "null"
            else -> value.toString()
        }

        fun sha256(text: String): String = MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }
    }
}
