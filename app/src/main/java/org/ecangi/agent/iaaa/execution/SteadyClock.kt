package org.ecangi.agent.iaaa.execution

import android.content.Context
import android.os.SystemClock
import android.provider.Settings

/**
 * How long ago something was, by a clock nobody can set: the time since the phone was switched on, with the count of its
 * starts beside it. The wall clock may be moved back, by him, by a flight or by the network, and would make an old
 * approval look new. After a restart the count differs and there is no answer; the wall clock then judges alone.
 */
internal object SteadyClock {
    /** Start count and milliseconds since then; null when the phone does not tell. */
    @Volatile var read: () -> Pair<Int, Long>? = { null }

    fun init(context: Context) {
        val app = context.applicationContext ?: context
        read = {
            val starts = Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, -1)
            if (starts < 0) null else starts to SystemClock.elapsedRealtime()
        }
    }

    /** To keep beside a date; empty when unknown. */
    fun stamp(): String = read()?.let { "${it.first}:${it.second}" }.orEmpty()

    /** Milliseconds since [stamp] was made, or null when it cannot be known (another start, an older record). */
    fun since(stamp: String): Long? {
        val parts = stamp.split(':').map { it.toLongOrNull() }
        val (starts, at) = parts.filterNotNull().takeIf { parts.size == 2 && it.size == 2 } ?: return null
        return read()?.takeIf { it.first.toLong() == starts }?.let { it.second - at }?.takeIf { it >= 0 }
    }
}
