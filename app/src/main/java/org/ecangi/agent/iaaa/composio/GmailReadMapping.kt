package org.ecangi.agent.iaaa.composio

import org.ecangi.agent.iaaa.NativeToolCall
import org.json.JSONObject

/** Maps the virtual read proposal to one existing guarded Gmail tool call, or null when it is not safe. */
internal object GmailReadMapping {
    private val readKeys = setOf("kind", "query", "max_results")
    private val addressOnly = Regex("""[^\s@<>,;:()"]+@[^\s@<>,;:()"]+\.[^\s@<>,;:()"]+""")
    private val parse = GmailIntentLookup::parse
    private val id = GmailIntentLookup::id
    private val listed = GmailIntentLookup::listed

    private fun readTarget(args: JSONObject, context: List<Pair<String, String>>, field: String): String? {
        val rows = listed(context)
        val index = args.opt("position") as? Int
        val exact = id(args.opt(field))
        return when {
            args.length() != 2 -> null
            index != null && index > 0 -> id(rows.getOrNull(index - 1)?.opt(field))
            args.opt("last") == true -> id(rows.lastOrNull()?.opt(field))
            exact != null && rows.any { id(it?.opt(field)) == exact } -> exact
            else -> null
        }
    }

    /** Maps the virtual read proposal to one existing guarded Gmail tool call, or null when it is not safe. */
    fun map(call: NativeToolCall, context: List<Pair<String, String>>): NativeToolCall? {
        val args = parse(call.arguments) ?: return null
        return when (val kind = args.opt("kind") as? String) {
            "open" -> target(call, args, context, "message_id", GmailTools.OPEN)
            "thread" -> target(call, args, context, "thread_id", GmailTools.THREAD)
            "list", "search" -> listing(call, args, kind.orEmpty())
            "history", "followup", "awaiting" -> insight(call, args, kind.orEmpty())
            else -> null
        }
    }

    private fun target(call: NativeToolCall, args: JSONObject, context: List<Pair<String, String>>, field: String,
                       tool: String): NativeToolCall? = readTarget(args, context, field)?.let {
        NativeToolCall(call.id, tool, JSONObject().put(field, it).toString())
    }

    private fun listing(call: NativeToolCall, args: JSONObject, kind: String): NativeToolCall? {
        val limit = listLimit(args)
        val query = args.opt("query") as? String
        if (limit == null || !queryAllowed(kind, args, query) || args.keys().asSequence().any { it !in readKeys })
            return null
        val native = JSONObject().put("max_results", limit)
        if (query != null) native.put("query", query)
        return NativeToolCall(call.id, GmailTools.LIST, native.toString())
    }

    /** History, follow-up and awaiting-reply views are fixed, bounded list queries; only history takes text. */
    private fun insight(call: NativeToolCall, args: JSONObject, kind: String): NativeToolCall? {
        val query = when (kind) {
            "history" -> (args.opt("query") as? String)?.takeIf { safeQuery(it) }?.let(::historyQuery)
            "followup" -> FOLLOWUP_QUERY.takeIf { !args.has("query") }
            else -> AWAITING_QUERY.takeIf { !args.has("query") }
        }
        if (query == null || args.keys().asSequence().any { it !in readKeys }) return null
        val native = JSONObject().put("max_results", MAX_LIST_SIZE).put("query", query)
        return NativeToolCall(call.id, GmailTools.LIST, native.toString())
    }

    private fun safeQuery(query: String): Boolean =
        query.isNotBlank() && query.length <= MAX_QUERY_CHARS && query.none { it.isISOControl() }

    private fun historyQuery(query: String): String = query.trim().let {
        if (addressOnly.matches(it)) "(from:$it OR to:$it)" else it
    }

    private fun listLimit(args: JSONObject): Int? =
        if (!args.has("max_results")) DEFAULT_LIST_SIZE
        else (args.opt("max_results") as? Int)?.takeIf { it in 1..MAX_LIST_SIZE }

    private fun queryAllowed(kind: String, args: JSONObject, query: String?): Boolean =
        if (kind == "search") !query.isNullOrBlank() && query.length <= MAX_QUERY_CHARS &&
            query.none { it.isISOControl() }
        else !args.has("query")
}

private const val DEFAULT_LIST_SIZE = 10
private const val MAX_LIST_SIZE = 20
private const val MAX_QUERY_CHARS = 300
private const val FOLLOWUP_QUERY = "is:unread newer_than:14d -category:promotions -category:social -category:updates"
private const val AWAITING_QUERY = "in:sent older_than:2d newer_than:21d"
