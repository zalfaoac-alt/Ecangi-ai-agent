package org.ecangi.agent.iaaa.composio

import org.json.JSONArray
import org.json.JSONObject

/**
 * Tells the model, every turn, which of the owner's apps are connected right now (owner's phone, Dec 11 2026: Eagle
 * answered "I have no access to your mailbox" while Gmail was connected). Only a successful live catalog read adds the
 * line; when the check fails nothing is claimed either way.
 */
internal object ComposioSituation {
    private const val FRESH_MS = 120_000L
    private var cached: Pair<Long, Apps>? = null

    /** [ended]: he linked them once and the link no longer works. */
    data class Apps(val connected: List<String>, val ended: List<String> = emptyList())

    /** So that the model neither tries them in vain nor speaks as if he had never linked them. */
    fun endedLine(ended: List<String>): String? = ended.takeIf { it.isNotEmpty() }?.let {
        "These apps were linked by the owner, but the link ended (checked live this turn): ${it.joinToString()}. " +
            "You cannot read or change anything in them now. If his request needs one of them, tell him that the link " +
            "ended and call composio_connect with that toolkit so that he can renew it."
    }

    fun line(connected: List<String>): String? = connected.takeIf { it.isNotEmpty() }?.let {
        "The owner's apps connected through Composio right now (checked live this turn): ${it.joinToString()}. " +
            (if ("gmail" in it) "For Gmail use the offered gmail_read_intent or the direct list/open/thread tools; for sending or replying use the offered write proposal and native approval. " else "") +
            "For the other apps call composio_search with that toolkit, then composio_execute, and answer from the result. " +
            "Never say you lack access to these apps or guess their content."
    }

    @Synchronized fun connected(now: Long, read: () -> List<ComposioClient.Toolkit>): Apps? {
        cached?.takeIf { now - it.first in 0 until FRESH_MS }?.let { return it.second }
        val list = try { read() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { return null }
        fun names(of: (ComposioClient.Toolkit) -> Boolean) = list.filter { it.enabled && !it.noAuth && of(it) }
            .map { it.slug.lowercase(java.util.Locale.ROOT) }.distinct().sorted()
        val connected = names { it.connected }
        val ended = names { it.connectionStatus in setOf(ComposioLinkState.EXPIRED, ComposioLinkState.REVOKED) } - connected
        return Apps(connected, ended).also { cached = now to it }
    }

    @Synchronized fun forget() { cached = null }

    fun attach(system: JSONArray, apps: Apps?): JSONArray {
        val text = listOfNotNull(apps?.connected?.let(::line), apps?.ended?.let(::endedLine)).joinToString("\n")
        if (text.isEmpty()) return system
        return JSONArray(system.toString()).put(JSONObject().put("role", "system").put("content", text))
    }
}
