package org.ecangi.agent.iaaa.execution

import android.content.Context
import android.os.SystemClock
import android.provider.Settings

/**
 * How long ago something was, by a clock nobody can set: the time since the phone was switched on, with the count of
 * its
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
    fun stamp(): String = read()?.takeIf { it.first >= 0 && it.second >= 0 }?.let { "${it.first}:${it.second}" }.orEmpty()

    private fun parsed(stamp: String): Pair<Int, Long>? {
        val parts = stamp.split(':')
        if (parts.size != 2 || parts.any { it.isEmpty() || it.any { c -> c !in '0'..'9' } }) return null
        val starts = parts[0].toIntOrNull()
        val at = parts[1].toLongOrNull()
        return if (starts != null && at != null) starts to at else null
    }

    /** Milliseconds since [stamp] was made, or null when it cannot be known (another start, an older record). */
    fun since(stamp: String): Long? {
        val (starts, at) = parsed(stamp) ?: return null
        return read()?.takeIf { it.first == starts && it.second >= at }?.let { it.second - at }
    }

    /** Empty legacy or a genuine earlier boot retains the wall-clock fallback; damaged/future same-boot evidence does not. */
    fun approvalExpired(stamp: String, maximum: Long): Boolean {
        if (stamp.isEmpty()) return false
        val parsed = parsed(stamp)
        return if (parsed == null) true else read()?.let { now ->
            now.first == parsed.first && (now.second < parsed.second || now.second - parsed.second > maximum)
        } ?: false
    }
}
