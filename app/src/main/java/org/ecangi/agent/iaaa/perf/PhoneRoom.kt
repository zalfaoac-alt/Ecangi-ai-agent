package org.ecangi.agent.iaaa.perf

import java.io.File
import java.io.IOException

/** The free space of the phone, asked before something large is written and when a write fails. */
internal object PhoneRoom {
    /** Below this a chat, a copy of the memory or a file may no longer fit: he is told before it happens. */
    const val LOW = 50L * 1024 * 1024
    /** Kept free for the small writes that must always succeed: the chats, reminders and Stop. */
    const val RESERVE = 8L * 1024 * 1024

    class Full : IOException("ENOSPC: the phone is full")

    /** Tests make the phone full. */
    @Volatile var free: (File) -> Long = ::usable

    fun low(dir: File): Boolean = free(dir) < LOW

    /** Throws [Full] unless [bytes] fit beside the reserve. */
    fun require(dir: File, bytes: Long) { if (free(dir) < bytes + RESERVE) throw Full() }

    /** Whether [e] came from a full phone: Android says it with the system's own code or with SQLite's. */
    fun isFull(e: Throwable): Boolean = generateSequence(e) { it.cause }.take(DEPTH).any {
        it is Full || it.javaClass.simpleName in SQLITE || it.message.orEmpty().let { m -> "ENOSPC" in m || "No space left" in m }
    }

    private fun usable(dir: File): Long = generateSequence(dir.absoluteFile) { it.parentFile }.firstOrNull { it.exists() }
        ?.usableSpace ?: 0

    private val SQLITE = setOf("SQLiteFullException", "SQLiteDiskIOException")
    private const val DEPTH = 8
}
