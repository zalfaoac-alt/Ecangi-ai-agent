package org.ecangi.agent.iaaa.orchestra

import org.json.JSONObject

/** How far a tool is from being usable now. The order is the order of preference. */
internal enum class Readiness { READY, OWNER_APPROVES_CALL, NEEDS_CONNECTION, LEAD_ONLY }

/** What is known about the price. Unknown is never shown as free. */
internal enum class ToolCost { FREE, UNKNOWN, PAID }

/** [origin] = what fails together: one app, one server. A fallback comes from another origin when there is one. */
internal class ToolAccess(val origin: String, val readiness: Readiness, val cost: ToolCost)

/** [call] = the existing Eagle tool that would run this one, with its fixed arguments; [schema] = its input. */
internal class ToolInput(val call: JSONObject, val schema: JSONObject? = null)

/**
 * One tool that could do a step, whatever offers it. It is a proposal only: the Eagle tool that would run it keeps its
 * own checks and approval, and they decide.
 */
internal class ToolOption(
    /** Stable identity, also the key of its track record: "composio:SLUG", "mcp:server/tool", "phone:name". */
    val key: String,
    val title: String,
    val description: String,
    private val access: ToolAccess,
    private val input: ToolInput,
    /** The place in the provider's own semantic search, 0 = first; null when the provider does not rank. */
    val providerRank: Int? = null
) {
    val origin: String get() = access.origin
    val readiness: Readiness get() = access.readiness
    val cost: ToolCost get() = access.cost
    val call: JSONObject get() = input.call
    val schema: JSONObject? get() = input.schema

    /** Results of connected apps are shown to the owner by the app itself and never reach the model. */
    val readableByModel: Boolean get() = !key.startsWith(COMPOSIO)

    companion object {
        const val COMPOSIO = "composio:"
        const val MCP = "mcp:"
        const val PHONE = "phone:"
        const val LEAD = "lead:"
    }
}
