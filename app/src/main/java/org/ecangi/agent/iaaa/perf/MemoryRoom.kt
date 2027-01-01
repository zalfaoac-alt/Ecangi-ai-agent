package org.ecangi.agent.iaaa.perf

import java.util.concurrent.CopyOnWriteArrayList

/**
 * How much memory a big piece of work may take, and what is given back when the phone runs short. What is given back
 * can always be read again; nothing of his is dropped.
 */
internal object MemoryRoom {
    /** Memory the phone can still give before it starts closing apps. Set at the start; plenty where unknown. */
    @Volatile var free: () -> Long = { Long.MAX_VALUE }

    private val givers = CopyOnWriteArrayList<() -> Unit>()

    /** Android's levels for an open app that is short of memory; the others say only that its window is not shown. */
    fun isShortage(level: Int): Boolean = level == RUNNING_LOW || level == RUNNING_CRITICAL

    /** [release] drops something that can be read again. */
    fun onShortage(release: () -> Unit) { givers += release }

    /** One that fails does not stop the others. */
    fun release(): Int = givers.count { runCatching { it() }.isSuccess }

    /**
     * The most pixels to open of a picture: [most], or fewer when memory is short. A picture is held as four bytes a
     * pixel, up to [COPIES] times while it is turned and made smaller. Never under [LEAST], still readable.
     */
    fun pixels(most: Long): Long {
        val room = free() / SHARE / (BYTES * COPIES)
        return room.coerceIn(minOf(LEAST, most), most)
    }

    private const val RUNNING_LOW = 10
    private const val RUNNING_CRITICAL = 15
    private const val BYTES = 4L
    private const val COPIES = 3L
    private const val SHARE = 2L
    const val LEAST = 2_000_000L
}
