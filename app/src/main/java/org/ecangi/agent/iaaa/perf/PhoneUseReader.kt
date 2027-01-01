package org.ecangi.agent.iaaa.perf

import android.content.Context
import android.net.TrafficStats
import android.os.Process
import android.os.health.HealthStats
import android.os.health.SystemHealthManager
import android.os.health.UidHealthStats

/** Android's own count of what Eagle, and only Eagle, used of the battery and the network. Needs no permission. */
internal object PhoneUseReader {
    /** Null where the phone does not give the counts: shown as unavailable, never as zero. */
    fun read(context: Context): PhoneUse? = runCatching {
        val stats = context.getSystemService(SystemHealthManager::class.java).takeMyUidSnapshot()
        val uid = Process.myUid()
        val received = TrafficStats.getUidRxBytes(uid)
        val sent = TrafficStats.getUidTxBytes(uid)
        PhoneUse(
            cpuMs = cpu(count(stats, UidHealthStats.MEASUREMENT_USER_CPU_TIME_MS) +
                count(stats, UidHealthStats.MEASUREMENT_SYSTEM_CPU_TIME_MS), Process.getElapsedCpuTime()),
            awakeMs = timers(stats, UidHealthStats.TIMERS_WAKELOCKS_PARTIAL) { it.time },
            jobs = timers(stats, UidHealthStats.TIMERS_JOBS) { it.count.toLong() },
            received = known(received), sent = known(sent))
    }.getOrNull()

    /** Some phones answer 0 for an app that is running this very line; then Eagle's own process is what is known. */
    fun cpu(ofPhone: Long, ofProcess: Long): Long = if (ofPhone > 0) ofPhone else ofProcess

    /** The phone answers -1 when it does not count the network of an app. */
    fun known(bytes: Long): Long = bytes.coerceAtLeast(0)

    private fun count(stats: HealthStats, key: Int): Long =
        if (stats.hasMeasurement(key)) stats.getMeasurement(key) else 0

    private fun timers(stats: HealthStats, key: Int, of: (android.os.health.TimerStat) -> Long): Long =
        if (stats.hasTimers(key)) stats.getTimers(key).values.sumOf(of) else 0
}
