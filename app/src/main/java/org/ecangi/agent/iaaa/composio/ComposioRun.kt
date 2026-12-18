package org.ecangi.agent.iaaa.composio

import java.util.Locale
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import org.ecangi.agent.iaaa.ToolAuthorization
import org.json.JSONArray
import org.json.JSONObject

/** Created by the foreground orchestrator, never reconstructed from model arguments. */
internal class ComposioRun(val authorization: ToolAuthorization) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ComposioRun>
    private val dispatched = mutableSetOf<String>()
    private val links = mutableSetOf<String>()
    @Synchronized fun reserveLink(toolkit: String): Boolean =
        links.add(toolkit.lowercase(Locale.ROOT))
    var unresolved = false
        private set
    @Synchronized fun reserve(slug: String, args: JSONObject): Boolean =
        !unresolved && dispatched.add(slug + ":" + canonical(args))

    fun markUnresolved() { unresolved = true }
    private val found = linkedSetOf<String>()
    /** Tool slugs composio_search returned in this turn: offered back when the model names one that does not exist. */
    @Synchronized fun discovered(slugs: List<String>) { found += slugs.take(40) }
    @Synchronized fun discovered(): List<String> = found.toList().take(20)
    private fun canonical(x: Any?): String = when (x) {
        is JSONObject -> x.keys().asSequence().sorted().joinToString(",", "{",
            "}") { JSONObject.quote(it) + ":" + canonical(x.opt(it)) }
        is JSONArray -> (0 until x.length()).joinToString(",", "[", "]") { canonical(x.opt(it)) }
        is String -> JSONObject.quote(x)
        else -> x.toString()
    }
}
