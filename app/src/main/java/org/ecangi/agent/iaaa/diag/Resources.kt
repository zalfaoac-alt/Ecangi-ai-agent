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
 * the existing UsageLedger (DeepSeek's own usage field); quotas of ChatGPT / Claude / Codex accounts are not knowable
 * here.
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
        return usage { UsageLedger(File(c.filesDir, "usage.json")).measuredDay(LocalDate.now()).let {
            if (!it.complete) throw IllegalStateException(it.reason) else it.day } } + listOf(
            Value("network since boot (this app)", if (rx != null && tx != null) rx + tx else null, "bytes", if (rx != null && tx != null) Basis.MEASURED else Basis.UNAVAILABLE),
            Value("memory (PSS)", mem.totalPss.toLong(), "KB", Basis.MEASURED),
            Value("CPU time of this process", Process.getElapsedCpuTime(), "ms", Basis.MEASURED),
            Value("battery level", battery, "%", if (battery != null) Basis.MEASURED else Basis.UNAVAILABLE),
            Value("battery used by Eagle", null, "", Basis.UNAVAILABLE),
            Value("app storage", dirSize(c.filesDir), "bytes", Basis.MEASURED))
    }

    /**
     * F09: a ledger that cannot be read gives UNAVAILABLE (no value), never a "measured" zero; zero is reported only
     * when the ledger was read and has no calls for today.
     */
    fun usage(read: () -> UsageLedger.Day?): List<Value> {
        val day = runCatching(read)
        fun v(name: String, unit: String, pick: (UsageLedger.Day) -> Long) = day.fold(
            { Value(name, it?.let(pick) ?: 0, unit, Basis.MEASURED) }, { Value(name, null, unit, Basis.UNAVAILABLE) })
        return listOf(v("model calls today (DeepSeek)", "calls") { it.calls }, v("input tokens today", "tokens") { it.input },
            v("output tokens today", "tokens") { it.output },
            // P8: the share DeepSeek served from its prefix cache (billed far cheaper); a stable prompt start raises
            // it.
            v("cached input tokens today", "tokens") { it.cached })
    }

    /**
     * F06: only the app's own operational stores (data files it keeps and caps) are watched for growth; his documents,
     * attachments, exports and caches are his content, not a defect.
     */
    fun operational(path: String): Boolean {
        val p = path.replace('\\', '/').lowercase()
        val content = listOf("documents/", "created/", "attachments/", "exports/", "export/", "shared/", "outputs/", "cache/", "photos/")
        return content.none { p.startsWith(it) || p.contains("/$it") } &&
            (p.endsWith(".json") || p.endsWith(".json.prev") || p.endsWith(".db") || p.endsWith(".log"))
    }

    fun dirSize(f: File): Long = if (f.isFile) f.length() else (f.listFiles() ?: emptyArray()).sumOf { dirSize(it) }

    /** Pure: store files over the warning size become incidents (names and sizes only). */
    fun largeStores(files: List<Pair<String, Long>>): List<Incident> = files.filter { operational(it.first) && it.second > STORE_WARN_BYTES }.map { (name, size) ->
        Incident(Incident.fingerprint("storage", "store-size", code = name), "storage", "store-size", Incident.Severity.P3,
            "A data file is large: $name", "stores stay small (capped)", "${size / 1024} KB",
            listOf("file=$name", "bytes=$size"), Incident.Cause.CONFIRMED)
    }

    fun storeFiles(c: Context): List<Pair<String, Long>> = c.filesDir.walkTopDown().filter { it.isFile }
        .map { it.relativeTo(c.filesDir).path to it.length() }.toList()

    fun line(v: Value) = "${v.name}: " + (v.value?.let { "$it ${v.unit}" } ?: "—") + " (${v.basis})"
}
