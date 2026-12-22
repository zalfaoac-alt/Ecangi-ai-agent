package org.ecangi.agent.iaaa.orchestra

import org.ecangi.agent.iaaa.composio.ComposioClient
import org.ecangi.agent.iaaa.composio.ComposioKey
import org.ecangi.agent.iaaa.composio.ComposioModule
import org.ecangi.agent.iaaa.mcp.McpAuthority
import org.ecangi.agent.iaaa.mcp.McpModule
import org.ecangi.agent.iaaa.mcp.McpRegistrySource
import org.ecangi.agent.iaaa.mcp.McpStore
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.screen.ScreenPolicy

/** The real sources. A module the owner switched off is not read, asked or proposed. */
internal class LivePorts(
    private val client: () -> ComposioClient?, private val store: McpStore, private val registry: ModuleRegistry
) : ScoutPorts {
    constructor(keys: ComposioKey, store: McpStore, registry: ModuleRegistry) :
        this({ if (keys.present()) keys.client() else null }, store, registry)

    /** Both halves are tied to this moment: any later stop or switch-off of the module ends them. */
    override fun begin(): SearchScope {
        val apps = registry.operationGeneration(ComposioModule.ID)
        val servers = registry.operationGeneration(McpModule.ID)
        fun same(id: String, then: ModuleRegistry.OperationGeneration?) =
            then != null && !ScreenPolicy.stopped.get() && registry.operationGeneration(id) == then
        return SearchScope({ same(ComposioModule.ID, apps) }, { same(McpModule.ID, servers) })
    }

    override fun phone(): List<ToolOption> = ToolSources.phone(registry.enabledTools())

    override fun knownMcp(): List<ToolOption> = ToolSources.mcp(store.all(), System.currentTimeMillis())

    override fun composioSearch(scope: SearchScope, need: String): List<ComposioClient.Hit> =
        within(scope) { it.search(need) }

    override fun composioCatalog(scope: SearchScope): List<ComposioClient.Toolkit> = within(scope) { it.toolkits() }

    override fun registrySearch(scope: SearchScope, topic: String): McpRegistrySource.Page =
        McpRegistrySource.scoped(McpAuthority.current().takeIf { scope.serversLive() }, scope::opened).search(topic)

    override fun knownUrls(): Set<String> = store.all().map { it.url }.toSet()

    private fun <T> within(scope: SearchScope, ask: (ComposioClient) -> List<T>): List<T> {
        val live = client() ?: return emptyList()
        return live.dispatchFence.discover(scope.composio) { ask(live) }
    }
}
