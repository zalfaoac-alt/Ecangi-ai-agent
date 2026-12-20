package org.ecangi.agent.iaaa.mcp

/** What the owner's approval card shows about the exact server and tool a call would reach (read at card time). */
internal object McpCardFacts {
    class Facts(
        val serverName: String, val url: String, val color: String, val reasons: List<String>, val cost: String,
        val origin: String, val readOnlyClaim: Boolean?, val destructiveClaim: Boolean?, val contract: String
    )

    /** Installed by the module; null in pure JVM tests, where the card says the server is not known. */
    @Volatile var lookup: (serverId: String, tool: String) -> Facts? = { _, _ -> null }

    fun lines(serverId: String, tool: String): String {
        val f = lookup(serverId, tool)
            ?: return "server: $serverId (not in Eagle's list)\ntool: $tool\n"
        return "server: ${f.serverName}\naddress: ${f.url}\norigin of address: ${f.origin}\ntool: $tool\n" +
            "colour: ${f.color} (${f.reasons.joinToString(", ")})\ncost: ${f.cost}\n" +
            "server says read-only: ${f.readOnlyClaim ?: "nothing"}, destructive: ${f.destructiveClaim ?: "nothing"}\n" +
            "contract: ${f.contract}\n"
    }
}
