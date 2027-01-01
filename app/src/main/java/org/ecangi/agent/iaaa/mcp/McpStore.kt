package org.ecangi.agent.iaaa.mcp

import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** The servers Eagle knows and what it recorded about their tools. One encrypted file; no secrets inside. */
internal class McpStore(private val file: File) {
    @Synchronized fun all(): List<McpServer> = SecureJson.text(file)?.let { decode(it) }.orEmpty()

    @Synchronized fun find(id: String): McpServer? = all().firstOrNull { it.id == id }

    @Synchronized fun put(server: McpServer) =
        write(all().filter { it.id != server.id } + server)

    /** The capacity/duplicate check and the insertion are one decision, even with overlapping add requests. */
    @Synchronized fun register(server: McpServer): String {
        val current = all()
        return when {
            current.any { it.id == server.id || runCatching { McpTransport.canonicalUrl(it.url) }.getOrNull() == server.url } ->
                "ALREADY_ADDED"
            current.size >= MAX_SERVERS -> "TOO_MANY_SERVERS"
            else -> { write(current + server); "ADDED" }
        }
    }

    @Synchronized fun update(id: String, change: (McpServer) -> McpServer): McpServer? {
        val current = find(id) ?: return null
        return change(current).also { put(it) }
    }

    @Synchronized fun remove(id: String) = write(all().filter { it.id != id })

    private fun write(servers: List<McpServer>) = SecureJson.write(file, encode(servers))

    companion object {
        const val MAX_SERVERS = 50

        private val instances = java.util.concurrent.ConcurrentHashMap<String, McpStore>()

        /** One store object per file, so the module and the owner's screen serialise on the same lock. */
        fun at(file: File): McpStore = instances.getOrPut(file.canonicalPath) { McpStore(file) }

        fun encode(servers: List<McpServer>): String = JSONObject().put("v", 1).put("servers", JSONArray().apply {
            servers.forEach { s -> put(JSONObject().put("id", s.id).put("name", s.name).put("url", s.url)
                .put("source", s.source.name).put("cost", s.cost.name).put("auto", s.ownerAutoRead)
                .put("checkedAt", s.checkedAt).put("error", s.lastError ?: JSONObject.NULL).put("unknown", JSONArray(s.unknown))
                .put("fixtures", JSONArray().apply { s.fixtures.forEach { f ->
                    put(JSONObject().put("tool", f.tool).put("args", f.arguments).put("expect", f.expect)
                        .put("match", f.match.name)) } })
                .put("tools", JSONArray().apply { s.tools.forEach { t -> put(tool(t)) } })) } }).toString()

        private fun tool(t: ToolRecord) = JSONObject().put("name", t.name).put("description", t.description.take(500))
            .put("contract", t.contractHash).put("descHash", t.descriptionHash)
            .put("readOnly", t.readOnlyHint ?: JSONObject.NULL).put("destructive", t.destructiveHint ?: JSONObject.NULL)
            .put("fixture", t.fixture.name).put("fixtureAt", t.fixtureAt).put("verified", t.verifiedHash ?: JSONObject.NULL).put("inputs", t.inputNames)
            .put("schema", t.schema ?: JSONObject.NULL)

        fun decode(text: String): List<McpServer> {
            val rows = JSONObject(text).optJSONArray("servers") ?: return emptyList()
            return (0 until rows.length()).mapNotNull { rows.optJSONObject(it)?.let(::server) }
        }

        private fun server(o: JSONObject): McpServer? {
            val source = runCatching { McpSource.valueOf(o.optString("source")) }.getOrNull() ?: return null
            val cost = runCatching { McpCost.valueOf(o.optString("cost")) }.getOrDefault(McpCost.UNKNOWN)
            val fixtures = o.optJSONArray("fixtures")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }
                .map { McpFixture(it.optString("tool"), it.optString("args"), it.optString("expect"),
                    runCatching { McpMatch.valueOf(it.optString("match")) }.getOrDefault(McpMatch.CONTAINS))
            } }.orEmpty()
            val tools = o.optJSONArray("tools")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::record) } }.orEmpty()
            return McpServer(o.optString("id"), o.optString("name"), o.optString("url"), source, cost, o.optBoolean("auto"),
                fixtures, tools, o.optLong("checkedAt"), o.optString("error").takeIf { o.has("error") && !o.isNull("error") && it.isNotEmpty() },
                o.optJSONArray("unknown")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty())
        }

        private fun record(o: JSONObject) = ToolRecord(o.optString("name"), o.optString("description"), o.optString("contract"),
            o.optString("descHash"), o.optBoolean("readOnly").takeIf { o.has("readOnly") && !o.isNull("readOnly") },
            o.optBoolean("destructive").takeIf { o.has("destructive") && !o.isNull("destructive") },
            runCatching { FixtureResult.valueOf(o.optString("fixture")) }.getOrDefault(FixtureResult.NONE), o.optLong("fixtureAt"),
            o.optString("verified").takeIf { o.has("verified") && !o.isNull("verified") && it.isNotEmpty() },
                o.optString("inputs"),
            o.optString("schema").takeIf { o.has("schema") && !o.isNull("schema") && it.isNotEmpty() })
    }
}
