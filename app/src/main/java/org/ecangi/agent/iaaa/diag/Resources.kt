package org.ecangi.agent.iaaa.diag

import android.content.Context
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Debug
import android.os.Process
import org.ecangi.agent.iaaa.UsageLedger
import java.io.File
import java.time.LocalDate

/**
 * Phase 5A resource and quota view: what can really be measured on the phone, sampled at the daily check (never
 * continuously). Each value says whether it is MEASURED, ESTIMATED or UNAVAILABLE. Model calls and tokens come from
 * the existing UsageLedger (DeepSeek's own usage field); quotas of ChatGPT / Claude / Codex accounts are not knowable here.
 */
object Resources {
    enum class Basis { MEASURED, ESTIMATED, UNAVAILABLE }
    data class Value(val name: String, val value: Long?, val unit: String, val basis: Basis)

    /** Store files grow; above this a P3 incident points at the file (sizes only, never contents). */
    const val STORE_WARN_BYTES = 5L * 1024 * 1024

    fun sample(c: Context): List<Value> {
        val uid = Process.myUid()
        fun traffic(v: Long) = if (v == TrafficStats.UNSUPPORTED.toLong()) null else v
        val rx = traffic(TrafficStats.getUidRxBytes(uid)); val tx = traffic(TrafficStats.getUidTxBytes(uid))
        val mem = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
        val battery = runCatching { (c.getSystemService(Context.BATTERY_SERVICE) as BatteryManager)
            .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).toLong() }.getOrNull()?.takeIf { it in 0..100 }
        val usage = runCatching { UsageLedger(File(c.filesDir, "usage.json")).day(LocalDate.now()) }.getOrNull()
        return listOf(
            Value("model calls today (DeepSeek)", usage?.calls ?: 0, "calls", Basis.MEASURED),
            Value("input tokens today", usage?.input ?: 0, "tokens", Basis.MEASURED),
            Value("output tokens today", usage?.output ?: 0, "tokens", Basis.MEASURED),
            Value("network since boot (this app)", if (rx != null && tx != null) rx + tx else null, "bytes", if (rx != null) Basis.MEASURED else Basis.UNAVAILABLE),
            Value("memory (PSS)", mem.totalPss.toLong(), "KB", Basis.MEASURED),
            Value("CPU time of this process", Process.getElapsedCpuTime(), "ms", Basis.MEASURED),
            Value("battery level", battery, "%", if (battery != null) Basis.MEASURED else Basis.UNAVAILABLE),
            Value("battery used by Eagle", null, "", Basis.UNAVAILABLE),
            Value("app storage", dirSize(c.filesDir), "bytes", Basis.MEASURED))
    }

    fun dirSize(f: File): Long = if (f.isFile) f.length() else (f.listFiles() ?: emptyArray()).sumOf { dirSize(it) }

    /** Pure: store files over the warning size become incidents (names and sizes only). */
    fun largeStores(files: List<Pair<String, Long>>): List<Incident> = files.filter { it.second > STORE_WARN_BYTES }.map { (name, size) ->
        Incident(Incident.fingerprint("storage", "store-size", code = name), "storage", "store-size", Incident.Severity.P3,
            "A data file is large: $name", "stores stay small (capped)", "${size / 1024} KB",
            listOf("file=$name", "bytes=$size"), Incident.Cause.CONFIRMED)
    }

    fun storeFiles(c: Context): List<Pair<String, Long>> = c.filesDir.walkTopDown().filter { it.isFile }
        .map { it.relativeTo(c.filesDir).path to it.length() }.toList()

    fun line(v: Value) = "${v.name}: " + (v.value?.let { "$it ${v.unit}" } ?: "—") + " (${v.basis})"
}
