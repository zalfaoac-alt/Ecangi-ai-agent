package org.ecangi.agent.iaaa.mcp

import org.json.JSONArray
import org.json.JSONObject

/** The model-facing views of the server list: a summary, a page of tools, one tool's exact schema, the best tools. */
internal class McpViews(private val hub: McpHub) {
    fun summary(s: McpServer): JSONObject {
        val colors = s.tools.groupingBy { hub.assess(s, it).color }.eachCount()
        return JSONObject().put("id", s.id).put("name", s.name).put("tools", s.tools.size)
            .put("green", colors[McpColor.GREEN] ?: 0).put("yellow", colors[McpColor.YELLOW] ?: 0)
            .put("red", colors[McpColor.RED] ?: 0).put("last_error", s.lastError ?: JSONObject.NULL)
    }

    /** One tool with its exact stored schema; the schema is bounded when stored, so this JSON stays small. */
    fun inspect(server: McpServer, name: String): String {
        val t = server.tools.firstOrNull { it.name == name } ?: return McpResults.denied("UNKNOWN_TOOL")
        val verdict = hub.assess(server, t)
        return JSONObject().put("server", server.name).put("tool", JSONObject().put("name", t.name)
            .put("contract", t.contractHash)
            .put("color", verdict.color.name).put("reasons", JSONArray(verdict.reasons))
            .put("read_only_claim", t.readOnlyHint ?: JSONObject.NULL)
            .put("destructive_claim", t.destructiveHint ?: JSONObject.NULL)
            .put("schema_status", if (t.schema != null) "AVAILABLE" else "UNAVAILABLE_TOO_LARGE_OR_UNKNOWN_SHAPE")
            .put("input_schema", t.schema?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject.NULL)
            .put("untrusted_description", t.description.take(DESCRIPTION_CHARS))).toString()
    }

    /** A page of names that always fits the output limit, with the total and where the next page starts. */
    fun listPage(server: McpServer, offset: Int): String {
        val rows = JSONArray()
        var next = offset
        while (next < server.tools.size) {
            val t = server.tools[next]
            val verdict = hub.assess(server, t)
            val row = JSONObject().put("name", t.name).put("contract", t.contractHash)
                .put("color", verdict.color.name).put("reasons", JSONArray(verdict.reasons.take(REASONS_SHOWN)))
            if (rows.length() > 0 && (rows.toString().length + row.toString().length) > PAGE_CHARS) break
            rows.put(row); next++
        }
        val more = next < server.tools.size
        return JSONObject().put("server", server.name).put("total", server.tools.size).put("offset", offset)
            .put("returned", rows.length()).put("next_offset", if (more) next else JSONObject.NULL)
            .put("complete", !more).put("tools", rows).toString()
    }

    /** The best few tools across servers, same order every time, with a fallback from a different server. */
    fun best(servers: List<McpServer>): JSONObject {
        val now = System.currentTimeMillis()
        val candidates = servers.flatMap { s -> s.tools.map { t -> McpRanker.Candidate(s, t, hub.assess(s, t).color) } }
        val ranked = McpRanker.rank(candidates, now)
        val (winner, fallback) = McpRanker.winnerAndFallback(ranked)
        fun row(r: McpRanker.Ranked?) = r?.let {
            JSONObject().put("server", it.candidate.server.id).put("tool", it.candidate.tool.name)
                .put("color", it.candidate.color.name).put("score", it.score)
                .put("latency_ms", it.candidate.latencyMs.takeIf { ms -> ms != Long.MAX_VALUE } ?: "unknown")
        } ?: JSONObject.NULL
        return JSONObject().put("basis", "trust_only_not_task_fit").put("winner", row(winner))
            .put("fallback", row(fallback))
            .put("ranked", JSONArray().apply { ranked.take(RANKED_SHOWN).forEach { put(row(it)) } })
    }

    companion object {
        const val PAGE_CHARS = 5_500
        private const val DESCRIPTION_CHARS = 600
        private const val REASONS_SHOWN = 3
        private const val RANKED_SHOWN = 5
    }
}
