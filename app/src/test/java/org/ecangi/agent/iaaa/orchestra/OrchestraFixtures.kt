package org.ecangi.agent.iaaa.orchestra

import org.ecangi.agent.iaaa.composio.ComposioClient
import org.ecangi.agent.iaaa.mcp.FixtureResult
import org.ecangi.agent.iaaa.mcp.McpCost
import org.ecangi.agent.iaaa.mcp.McpRegistrySource
import org.ecangi.agent.iaaa.mcp.McpServer
import org.ecangi.agent.iaaa.mcp.McpSource
import org.ecangi.agent.iaaa.mcp.ToolRecord
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files

/** Shared builders for the orchestration tests. No network anywhere. */
internal object OrchestraFixtures {
    const val NOW = 1_800_000_000_000L

    fun option(key: String, title: String, description: String = "",
        access: ToolAccess = access(key), rank: Int? = null) = ToolOption(key, title, description, access,
        ToolInput(JSONObject().put("tool", title), JSONObject().put("type", "object")), rank)

    fun access(origin: String, cost: ToolCost = ToolCost.UNKNOWN, readiness: Readiness = Readiness.READY) =
        ToolAccess(origin, readiness, cost)

    fun experience(now: () -> Long = { NOW }, file: File = file()) = ToolExperience(file, now)
    fun file() = File(Files.createTempDirectory("orchestra").toFile(), "tool_experience.json")

    fun hit(slug: String, app: String, about: String, connected: Boolean = false) =
        ComposioClient.Hit(slug, app, about, JSONObject().put("type", "object"), connected)

    fun app(slug: String, connected: Boolean = false, enabled: Boolean = true, noAuth: Boolean = false) =
        ComposioClient.Toolkit(slug, enabled, noAuth, connected)

    fun lead(name: String, url: String) = McpRegistrySource.Candidate(name, "about $name", url, "1")

    fun record(name: String, about: String, proven: Boolean = false) = ToolRecord(name, about, "c-$name", "d",
        true, false, if (proven) FixtureResult.PASS else FixtureResult.NONE, if (proven) NOW else 0,
        if (proven) "c-$name" else null, "", """{"type":"object"}""")

    fun server(id: String, vararg tools: ToolRecord, cost: McpCost = McpCost.FREE) = McpServer(id, "Server $id",
        "https://$id.example.com/mcp", McpSource.OWNER, cost, ownerAutoRead = true, tools = tools.toList())

    fun steps(vararg needs: String) = JSONObject().put("steps", JSONArray().apply {
        needs.forEach { put(JSONObject().put("need", it)) } })

    fun step(need: String, topic: String = "", after: List<Int> = emptyList()) = JSONObject().put("need", need).apply {
        if (topic.isNotEmpty()) put("topic", topic)
        if (after.isNotEmpty()) put("after", JSONArray(after))
    }

    fun request(vararg rows: JSONObject, onPhone: Boolean = false) = ToolRequest.parse(JSONObject()
        .put("steps", JSONArray(rows.toList())).put("on_phone_only", onPhone))!!

    fun pick(option: ToolOption, confirmed: Boolean = true, serves: Boolean = true) =
        ToolPicker.Pick(option, 0.9, confirmed, serves, false)

    fun covered(steps: Int, vararg gaps: Pair<Int, String>) = Coverage(steps).apply {
        setAll("composio", Coverage.SEARCHED)
        gaps.forEach { (step, state) -> set(step, "composio", state) }
    }

    class Ports : ScoutPorts {
        var phone: () -> List<ToolOption> = { emptyList() }
        var known: () -> List<ToolOption> = { emptyList() }
        @Volatile var composioOn = true
        @Volatile var registryOn = true
        var search: (String) -> List<ComposioClient.Hit> = { emptyList() }
        var catalog: () -> List<ComposioClient.Toolkit> = { emptyList() }
        var registry: (String) -> List<McpRegistrySource.Candidate> = { emptyList() }
        var morePages = false
        val asked: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf<String>())

        override fun begin() = SearchScope({ composioOn }, { registryOn })
        override fun phone() = phone.invoke()
        override fun knownMcp() = known()
        override fun composioSearch(scope: SearchScope, need: String) = search(need.also { asked += "composio:$it" })
        override fun composioCatalog(scope: SearchScope) = catalog().also { asked += "catalog" }
        override fun registrySearch(scope: SearchScope, topic: String) =
            McpRegistrySource.Page(registry(topic.also { asked += "registry:$it" }), morePages)
        override fun knownUrls() = emptySet<String>()
    }
}
