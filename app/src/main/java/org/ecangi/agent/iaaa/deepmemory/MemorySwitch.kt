package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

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
    private val TOOLS = setOf("remember", "recall", "connect_dots", "learn_lesson", "research_library", "use_skill")

    private val guard = Any()
    private val revision = AtomicLong()
    val generation: Long get() = revision.get()

    /** A switch-off revokes every existing permit, even if the owner later switches back on. */
    class Permit internal constructor(private val current: () -> Boolean) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<Permit>
        fun holds(): Boolean = current()
    }

    fun permit(context: Context): Permit = synchronized(guard) {
        val app = context.applicationContext
        val seen = generation
        val initiallyOn = !off(app)
        Permit { synchronized(guard) { initiallyOn && generation == seen && !off(app) } }
    }

    /** Work that takes time: a boolean off/on cycle is a revocation, not a renewal of the old work. */
    suspend fun <T> whileOn(on: () -> Boolean, work: suspend () -> T): T? {
        val seen = generation
        return if (on() && generation == seen) work().takeIf { on() && generation == seen } else null
    }

    fun off(context: Context): Boolean = prefs(context).getBoolean(KEY, false)

    fun set(context: Context, off: Boolean) = synchronized(guard) {
        val saved = prefs(context)
        if (saved.getBoolean(KEY, false) != off) {
            revision.incrementAndGet()
            saved.edit().putBoolean(KEY, off).apply()
        }
    }

    /** Forgetting stays possible while memory is off. */
    fun permits(off: Boolean, tool: String): Boolean = !off || tool !in TOOLS

    const val REVOKED = "MEMORY_PERMISSION_REVOKED"
    fun permits(permit: Permit?, tool: String): Boolean = permits(permit?.holds() == false, tool)

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
