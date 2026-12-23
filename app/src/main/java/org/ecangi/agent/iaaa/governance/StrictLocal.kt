package org.ecangi.agent.iaaa.governance

import android.content.Context

/**
 * Owner's strict-local mode. Definition: while it is on, no tool that reaches an outside service runs (web search and
 * pages, Composio apps, MCP servers, the council, tool discovery, photo description, YouTube, creative insight). What
 * stays: everything on the phone (files, photos, calendar, alarms, screen control, memory). The chat itself still goes
 * to the model provider, because the model is not on the phone; this mode says so instead of hiding it.
 */
object StrictLocal {
    const val CODE = "STRICT_LOCAL"
    private const val PREFS = "eagle_strict_local"
    private const val KEY = "on"

    private val OUTSIDE = setOf("web_search", "read_web_page", "composio_search", "composio_connect",
        "composio_execute", "mcp_servers", "mcp_tools", "mcp_read", "mcp_act", "mcp_discover", "mcp_add_server",
        "council_ask", "tool_find", "tool_details", "gmail_list", "gmail_open", "gmail_thread", "photos_describe",
        "youtube_video", "creative_insight")

    @Volatile private var enabled = false

    /** Process start: loads his saved choice. */
    fun install(context: Context) {
        enabled = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)
    }

    fun on(): Boolean = enabled

    fun set(context: Context, on: Boolean) {
        enabled = on
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply()
    }

    /** Pure: is [tool] refused under [localOnly]? */
    fun refuses(tool: String, localOnly: Boolean) = localOnly && tool in OUTSIDE

    fun blocks(tool: String) = refuses(tool, enabled)

    /** Pure: menu title in the owner's language. */
    fun title(lang: String, on: Boolean): String {
        val head = when (lang) {
            "ar" -> "الوضع المحلي الصارم"
            "fr" -> "Mode local strict"
            else -> "Strict local mode"
        }
        val state = when (lang) {
            "ar" -> if (on) "مفعّل" else "متوقف"
            "fr" -> if (on) "activé" else "désactivé"
            else -> if (on) "on" else "off"
        }
        return "$head: $state"
    }

    /** Pure: what the refusal tells the owner. */
    fun note(lang: String) = when (lang) {
        "ar" -> "الوضع المحلي الصارم مفعّل: لا أستخدم أي خدمة خارجية. المحادثة نفسها تبقى مع النموذج."
        "fr" -> "Mode local strict activé : aucun service externe n'est utilisé. Le chat reste avec le modèle."
        else -> "Strict local mode is on: no outside service is used. The chat itself still goes to the model."
    }
}
