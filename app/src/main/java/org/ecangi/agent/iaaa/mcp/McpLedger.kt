package org.ecangi.agent.iaaa.mcp

import org.json.JSONObject

/**
 * The durable record of calls whose outcome is unknown. A call is written down BEFORE it is sent, in the same locked
 * step that checks for an unresolved identical call; if it cannot be written nothing is sent. The record is removed
 * only when the outcome is certain: a result arrived, or the request provably never left. Anything else (a lost
 * reply, a crash, a cancel after the send) stays until the owner clears that exact item.
 */
internal class McpLedger(private val store: McpStore, private val clock: () -> Long) {
    class Unresolved(val key: String, val at: Long, val tool: String)

    private class Reservation(val entry: String?, val code: String)

    fun unresolved(id: String): List<Unresolved> = store.find(id)?.unknown.orEmpty().mapNotNull(::parse)

    private fun parse(entry: String): Unresolved? {
        val parts = entry.split(':', limit = PARTS)
        return if (parts.size < 2) null
        else Unresolved(parts[0], parts[1].toLongOrNull() ?: 0, parts.getOrElse(2) { "" })
    }

    /** One exact item (or all, when [key] is null) may be repeated again; false when the server is unknown. */
    fun clear(id: String, key: String? = null): Boolean = store.update(id) { s ->
        s.copy(unknown = if (key == null) emptyList() else s.unknown.filterNot { it.startsWith("$key:") })
    } != null

    private fun reserve(serverId: String, tool: String, key: String): Reservation {
        val entry = "$key:${clock()}:$tool"
        var verdict = ""
        val stored = runCatching {
            store.update(serverId) { s ->
                verdict = when {
                    s.unknown.any { it.startsWith("$key:") } -> "OUTCOME_UNKNOWN_DO_NOT_REPEAT"
                    s.unknown.size >= MAX_UNRESOLVED -> "UNRESOLVED_LIMIT"
                    else -> ""
                }
                if (verdict.isEmpty()) s.copy(unknown = s.unknown + entry) else s
            }
        }
        val code = when {
            stored.isFailure -> "STORE_UNAVAILABLE"       // nothing was sent
            stored.getOrNull() == null -> "UNKNOWN_SERVER"
            else -> verdict
        }
        return Reservation(entry.takeIf { code.isEmpty() }, code)
    }

    private fun release(serverId: String, entry: String) {
        runCatching { store.update(serverId) { s -> s.copy(unknown = s.unknown - entry) } }
    }

    /** Sends one call under the ledger's rules; throws [McpFailure] with the exact reason when it was not answered. */
    fun send(
        serverId: String, tool: String, arguments: JSONObject, client: McpClient, certainIfError: Boolean = false
    ): McpClient.CallResult {
        val key = McpToolDescriptor.sha256(serverId + "|" + tool + "|" + McpToolDescriptor.canonical(arguments))
        val reservation = reserve(serverId, tool, key)
        val entry = reservation.entry ?: throw McpFailure(reservation.code)
        val outcome = runCatching { client.callTool(tool, arguments) }
        outcome.exceptionOrNull()?.let { e ->
            // Certain only when the request never left. A server that answers an action with an error (HTTP 4xx, a
            // JSON-RPC error) may have acted first, so its word does not release the record.
            val failure = e as? McpFailure ?: McpFailure("OUTCOME_UNKNOWN", e.javaClass.simpleName, sent = true)
            val unclear = failure.code == "OUTCOME_UNKNOWN" || (failure.sent && !certainIfError)
            if (!unclear) release(serverId, entry)
            throw if (unclear) McpFailure("OUTCOME_UNKNOWN", failure.code, sent = true) else failure
        }
        val result = outcome.getOrThrow()
        // An error from the server after an action was sent does not prove nothing happened: it stays unresolved.
        if (!result.isError || certainIfError) release(serverId, entry)
        return result
    }

    companion object {
        const val MAX_UNRESOLVED = 50
        private const val PARTS = 3
        val NOT_SENT = setOf("OUTCOME_UNKNOWN_DO_NOT_REPEAT", "UNRESOLVED_LIMIT", "STORE_UNAVAILABLE",
            "UNKNOWN_SERVER", "STOPPED")
    }
}
