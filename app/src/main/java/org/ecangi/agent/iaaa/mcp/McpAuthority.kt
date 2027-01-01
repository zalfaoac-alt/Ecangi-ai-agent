package org.ecangi.agent.iaaa.mcp

/**
 * The one answer to "may anything leave the phone for MCP right now?". Every entry point (the model's tools, the
 * owner's management screen, discovery) ends in the transport, which asks here before each request. The answer is
 * a generation number, or null while the owner's Stop or a disabled module forbids network work; an operation that
 * began in one generation can never continue in another, so a stop followed by a quick re-enable ends old work.
 */
internal object McpAuthority {
    /** Pure JVM tests run with no registry: always allowed, one generation. The app installs the real check. */
    @Volatile var current: () -> Long? = { 0L }
}
