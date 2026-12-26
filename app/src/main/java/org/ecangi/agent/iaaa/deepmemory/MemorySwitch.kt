package org.ecangi.agent.iaaa.deepmemory

import android.content.Context

/**
 * His own switch for the long-term memory. Off: nothing new is learned, nothing kept is read or sent, and the memory
 * tools are not offered. Nothing is deleted, chats are still saved and backed up, and switching it on brings all back.
 */
internal object MemorySwitch {
    private const val PREFS = "deepmemory"
    private const val KEY = "memory_off"
    const val NOTE = "MEMORY: the owner switched long-term memory off. Use only this conversation. Do not claim to " +
        "remember or to save anything; if he asks for it, say the memory is switched off and that he can switch it " +
        "on in the Memory screen."
    private val TOOLS = setOf("remember", "recall", "connect_dots", "learn_lesson")

    /** Work that takes time: not begun when memory is off, and its result dropped when he switched it off meanwhile. */
    suspend fun <T> whileOn(on: () -> Boolean, work: suspend () -> T): T? = if (on()) work().takeIf { on() } else null

    fun off(context: Context): Boolean = prefs(context).getBoolean(KEY, false)

    fun set(context: Context, off: Boolean) = prefs(context).edit().putBoolean(KEY, off).apply()

    /** Forgetting stays possible while memory is off. */
    fun permits(off: Boolean, tool: String): Boolean = !off || tool !in TOOLS

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
