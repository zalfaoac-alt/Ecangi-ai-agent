package org.ecangi.agent.iaaa.mcp

/**
 * Where a server's address came from, recorded truthfully whatever the owner later approves. OWNER: typed by him or
 * written in his own message. CATALOG: bundled. REGISTRY: listed by the official registry (a lead, not an endorsement).
 * MODEL: proposed by the model with no owner or registry source. Approving an add never upgrades its origin.
 */
internal enum class McpSource { OWNER, CATALOG, REGISTRY, MODEL }

/** What the owner or the catalog says the server costs. Unknown is never treated as free. */
internal enum class McpCost { FREE, UNKNOWN, PAID, CARD_REQUIRED }

internal enum class FixtureResult { NONE, PASS, FAIL }

internal enum class McpColor { GREEN, YELLOW, RED }

/** How the answer is compared: EXACT = the whole trimmed answer equals the expectation; CONTAINS = appears inside. */
internal enum class McpMatch { EXACT, CONTAINS }

/**
 * A known-answer test for a read-only tool: call it with [arguments]; the answer must match [expect] as [match] says.
 * CONTAINS cannot tell "Paris" from "Not Paris", so only EXACT is offered by default.
 */
internal data class McpFixture(
    val tool: String, val arguments: String, val expect: String, val match: McpMatch = McpMatch.EXACT
) {
    fun accepts(text: String) = if (match == McpMatch.EXACT) text.trim() == expect else text.contains(expect)
}

/** What Eagle recorded about one tool the last time it checked it. */
internal data class ToolRecord(
    val name: String,
    val description: String,
    val contractHash: String,
    val descriptionHash: String,
    val readOnlyHint: Boolean?,
    val destructiveHint: Boolean?,
    val fixture: FixtureResult = FixtureResult.NONE,
    val fixtureAt: Long = 0,
    /** The contract hash that was current when the fixture last passed; a different hash later means drift. */
    val verifiedHash: String? = null,
    /** Names of the input fields, so the financial check also sees what the tool asks for. */
    val inputNames: String = "",
    /** The tool's exact input schema as canonical JSON, or null when it is too large or too deep to be checked. */
    val schema: String? = null
)

internal data class McpServer(
    val id: String,
    val name: String,
    val url: String,
    val source: McpSource,
    val cost: McpCost,
    /** Set only by the owner, in the screen. Never by the model, a tool result or a web page. */
    val ownerAutoRead: Boolean = false,
    val fixtures: List<McpFixture> = emptyList(),
    val tools: List<ToolRecord> = emptyList(),
    val checkedAt: Long = 0,
    val lastError: String? = null,
    /** "key:time" of calls whose outcome is unknown; the same call is not repeated until the owner allows it. */
    val unknown: List<String> = emptyList()
)
