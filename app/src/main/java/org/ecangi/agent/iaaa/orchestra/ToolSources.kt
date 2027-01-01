package org.ecangi.agent.iaaa.orchestra

import org.ecangi.agent.iaaa.composio.ComposioClient
import org.ecangi.agent.iaaa.composio.ComposioOffers
import org.ecangi.agent.iaaa.governance.ActionGate
import org.ecangi.agent.iaaa.mcp.McpColor
import org.ecangi.agent.iaaa.mcp.McpCost
import org.ecangi.agent.iaaa.mcp.McpRegistrySource
import org.ecangi.agent.iaaa.mcp.McpServer
import org.ecangi.agent.iaaa.mcp.McpTrust
import org.ecangi.agent.iaaa.mcp.ToolRecord
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.json.JSONObject

/** Turns what each provider offers into the same shape. Pure: no network, no permission, nothing runs here. */
internal object ToolSources {
    private const val DESCRIPTION = 300
    /** These find or reach other tools, or ask outside models; they are the road, not the destination. */
    private val CONNECTORS = setOf("composio", "mcp", "council", OrchestraModule.ID)
    private val NO_OUTSIDE_PRICE = setOf(ActionGate.Category.PRIVATE_READ, ActionGate.Category.DEVICE_REVERSIBLE,
        ActionGate.Category.DEVICE_CONTROL)
    private const val NIGHT_WORK = "overnight"   // queues paid research, so it is not free although reversible

    fun phone(tools: List<ModuleRegistry.BoundTool>): List<ToolOption> =
        tools.filter { it.moduleId !in CONNECTORS }.map { bound ->
            val name = bound.tool.definition.name
            val free = bound.moduleId != NIGHT_WORK && ActionGate.categoryOf(name) in NO_OUTSIDE_PRICE
            ToolOption(ToolOption.PHONE + name, name, bound.tool.definition.description.take(DESCRIPTION),
                ToolAccess(ToolOption.PHONE + bound.moduleId, Readiness.READY,
                    if (free) ToolCost.FREE else ToolCost.UNKNOWN), ToolInput(call(name, null)))
        }

    /** [catalog] null = the app list could not be read: nothing is called connected or ready on the search's word. */
    fun composio(hits: List<ComposioClient.Hit>, catalog: List<ComposioClient.Toolkit>?): List<ToolOption> {
        val apps = catalog?.associateBy { ComposioOffers.key(it.slug) }
        return hits.filter { ComposioOffers.proper(it) }.mapIndexedNotNull { place, hit ->
            val app = apps?.let { ComposioOffers.offered(hit, it) }
            val slug = ComposioOffers.key(hit.toolkit)
            val readiness = when {
                app == null -> Readiness.UNVERIFIED
                app.connected || app.noAuth -> Readiness.CONNECTED
                else -> Readiness.NEEDS_CONNECTION
            }
            val run = call("composio_execute", JSONObject().put("tool_slug", hit.slug))
            val next = if (readiness == Readiness.CONNECTED) run
                else call("composio_connect", JSONObject().put("toolkit", slug)).put("then", run)
            if (apps != null && app == null) null else ToolOption(ToolOption.COMPOSIO + hit.slug, hit.slug,
                hit.description.take(DESCRIPTION),
                ToolAccess(ToolOption.COMPOSIO + slug, readiness, ToolCost.UNKNOWN), ToolInput(next, hit.schema), place)
        }
    }

    /** Red tools are never proposed, nor are tools whose input Eagle could not check before sending. */
    fun mcp(servers: List<McpServer>, now: Long): List<ToolOption> = servers.flatMap { server ->
        server.tools.mapNotNull { tool ->
            val color = McpTrust.assess(server, tool, now).color
            val schema = tool.schema?.let { runCatching { JSONObject(it) }.getOrNull() }
            if (color == McpColor.RED || schema == null) null else mcp(server, tool, color, schema)
        }
    }

    private fun mcp(server: McpServer, tool: ToolRecord, color: McpColor, schema: JSONObject): ToolOption {
        val green = color == McpColor.GREEN
        val cost = when (server.cost) {
            McpCost.FREE -> ToolCost.FREE
            McpCost.UNKNOWN -> ToolCost.UNKNOWN
            McpCost.PAID, McpCost.CARD_REQUIRED -> ToolCost.PAID
        }
        val run = JSONObject().put("server", server.id).put("tool", tool.name).put("contract", tool.contractHash)
        val access = ToolAccess(ToolOption.MCP + server.id,
            if (green) Readiness.READY else Readiness.OWNER_APPROVES_CALL, cost)
        return ToolOption(ToolOption.MCP + server.id + "/" + tool.name, tool.name,
            (server.name + ": " + tool.description).take(DESCRIPTION), access,
            ToolInput(call(if (green) "mcp_read" else "mcp_act", run), schema))
    }

    /** Servers Eagle does not know yet, found by name only: a place to look, never a tool that fits or is ready. */
    fun leads(found: List<McpRegistrySource.Candidate>, known: Set<String>): List<ToolOption> =
        found.filter { it.url !in known }.map { c ->
            val add = JSONObject().put("name", c.name).put("url", c.url)
            ToolOption(ToolOption.LEAD + c.url, c.name, c.description.take(DESCRIPTION),
                ToolAccess(ToolOption.LEAD + c.url, Readiness.LEAD_ONLY, ToolCost.UNKNOWN),
                ToolInput(call("mcp_add_server", add)))
        }

    private fun call(tool: String, arguments: JSONObject?) = JSONObject().put("tool", tool)
        .apply { arguments?.let { put("arguments", it) } }
}
