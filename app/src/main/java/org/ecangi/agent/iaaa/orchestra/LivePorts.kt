package org.ecangi.agent.iaaa.orchestra

import org.ecangi.agent.iaaa.composio.ComposioClient
import org.ecangi.agent.iaaa.composio.ComposioKey
import org.ecangi.agent.iaaa.composio.ComposioModule
import org.ecangi.agent.iaaa.mcp.McpModule
import org.ecangi.agent.iaaa.mcp.McpRegistrySource
import org.ecangi.agent.iaaa.mcp.McpStore
import org.ecangi.agent.iaaa.modules.ModuleRegistry

/** The real sources. A module the owner switched off is not read, asked or proposed. */
internal class LivePorts(
    private val keys: ComposioKey?, private val store: McpStore, private val registry: ModuleRegistry
) : ScoutPorts {
    override fun phone(): List<ToolOption> = ToolSources.phone(registry.enabledTools())

    override fun knownMcp(): List<ToolOption> =
        if (registryOn()) ToolSources.mcp(store.all(), System.currentTimeMillis()) else emptyList()

    override fun composioOn(): Boolean = keys != null && registry.isEnabled(ComposioModule.ID)

    override fun composioSearch(need: String): List<ComposioClient.Hit> = keys?.client()?.search(need).orEmpty()

    override fun composioCatalog(): List<ComposioClient.Toolkit> = keys?.client()?.toolkits().orEmpty()

    override fun registryOn(): Boolean = registry.isEnabled(McpModule.ID)

    override fun registrySearch(topic: String): List<McpRegistrySource.Candidate> =
        McpRegistrySource().search(topic).candidates

    override fun knownUrls(): Set<String> = store.all().map { it.url }.toSet()
}
