package org.ecangi.agent.cleanv2

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * PRC-13: how long deleted chats stay in the trash. Never emptied unless he chooses a time; the time counts from the
 * day
 * Eagle first saw the chat in the trash, and starts again when he took it out and put it back.
 */
internal object Retention {
    const val PREFS = "eagle_retention"
    private const val DAYS = "days"
    private const val SEEN = "seen"
    private const val DAY_MILLIS = 86_400_000L

    /** 0 = he empties it himself. */
    val CHOICES = listOf(0, 30, 90, 365)

    data class Plan(val seen: Map<String, Long>, val due: List<ChatSession>)

    fun next(days: Int): Int = CHOICES[(CHOICES.indexOf(days) + 1) % CHOICES.size]

    fun title(days: Int): String =
        if (days == 0) tr("تفريغ سلة المحادثات: أنت تفرغها") else tr("تفريغ سلة المحادثات: بعد %s يوماً", days)

    /** Pure: when each chat in the trash was first seen there, and those whose time is over. A clock set back never hurries it. */
    fun plan(chats: List<ChatSession>, seen: Map<String, Long>, days: Int, now: Long): Plan {
        val binned = chats.filter { it.trashed }
        val since = binned.mapNotNull { chat ->
            val first = seen[key(chat)]?.takeIf { it >= 0L } ?: now.takeIf { it >= 0L }
            first?.let { key(chat) to it }
        }.toMap()
        val due = if (days <= 0 || now < 0L) emptyList() else binned.filter {
            since[key(it)]?.let { first -> now >= first && now - first >= days * DAY_MILLIS } == true
        }
        return Plan(since, due)
    }

    private fun key(chat: ChatSession) = chat.id + ":" + chat.trashRevision

    /** Corrupt, coerced, or missing timestamps cannot be a reason to erase a conversation. */
    internal fun seenTimes(old: JSONObject): Map<String, Long> = old.keys().asSequence().mapNotNull { key ->
        val time = when (val value = old.opt(key)) { is Int -> value.toLong(); is Long -> value; else -> null }
        time?.takeIf { it >= 0L }?.let { key to it }
    }.toMap()

    fun days(context: Context): Int = prefs(context).getInt(DAYS, 0).takeIf { it in CHOICES } ?: 0

    fun set(context: Context, days: Int) = prefs(context).edit().putInt(DAYS, days).apply()

    fun resume(context: Context) { CoroutineScope(Dispatchers.IO).launch { runCatching { run(context) } } }

    /** At every opening of Eagle. Chats that cannot be read are not touched. */
    suspend fun run(context: Context, now: Long = System.currentTimeMillis()) {
        val chats = ChatHistoryManager.loadSessions(context)
        if (ChatHistoryManager.unreadable) return
        val old = runCatching { JSONObject(prefs(context).getString(SEEN, "{}")!!) }.getOrDefault(JSONObject())
        val plan = plan(chats, seenTimes(old), days(context), now)
        prefs(context).edit().putString(SEEN, JSONObject(plan.seen).toString()).apply()
        if (plan.due.isNotEmpty()) ChatDeletion.forGood(context, plan.due)
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
