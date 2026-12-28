package org.ecangi.agent.iaaa

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.spend.StreamUsageTap
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/**
 * What Eagle spends at DeepSeek: every reply's token counts are added up per day on the phone, and the real
 * account balance is read from DeepSeek on request (same host, same key). Nothing else is sent anywhere.
 */
class UsageLedger(private val file: File, private val renameDamaged: (File, File) -> Boolean = File::renameTo) : Interceptor {
    /** Every model client, the backup and the usage card hold their own ledger over the one file. */
    private val lock = StorageRecovery.lockOf(file)

    data class Day(val calls: Long, val input: Long, val cached: Long, val output: Long)

    companion object {
        fun parseUsage(body: String): Day? = runCatching {
            JSONObject(body).optJSONObject("usage")?.let { u ->
                Day(1, u.optLong("prompt_tokens"), u.optLong("prompt_cache_hit_tokens"), u.optLong("completion_tokens"))
            }
        }.getOrNull()

        fun parseBalance(body: String): String? = runCatching {
            val info = JSONObject(body).getJSONArray("balance_infos").getJSONObject(0)
            info.getString("total_balance") + " " + info.optString("currency", "USD")
        }.getOrNull()

        /** "12 طلباً · 48 ألف رمز" style line, in thousands of tokens. */
        fun line(d: Day?): String {
            if (d == null || d.calls == 0L) return "0"
            val tokens = (d.input + d.output + 500) / 1000
            val cache = d.cached * 100 / maxOf(1, d.input)
            return tr("%s طلب · %s ألف رمز (%s% من التخزين المؤقت)", d.calls, tokens, cache)
        }

        fun balance(key: String): String? = runCatching {
            val client = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build()
            client.newCall(Request.Builder().url("https://api.deepseek.com/user/balance").header("Authorization", "Bearer $key").build())
                .execute().use { r -> parseBalance(r.body?.string().orEmpty()) }
        }.getOrNull()
    }

    fun add(day: LocalDate, d: Day): Unit = synchronized(lock) {
        val all = read(forWrite = true)
        val old = all.optJSONObject(day.toString())
        all.put(day.toString(), JSONObject().put("calls", (old?.optLong("calls") ?: 0) + d.calls)
            .put("input", (old?.optLong("input") ?: 0) + d.input).put("cached", (old?.optLong("cached") ?: 0) + d.cached)
            .put("output", (old?.optLong("output") ?: 0) + d.output))
        writeAll(all)
    }

    private fun writeAll(all: JSONObject) {
        if (org.ecangi.agent.iaaa.deepmemory.SecureJson.isRouted(file)) { org.ecangi.agent.iaaa.deepmemory.SecureJson.write(file, all.toString()); return }
        StorageRecovery.writeAtomically(file, all.toString())
    }

    /** EAG-014: every recorded day, for the owner's encrypted backup. */
    fun exportDays(): JSONObject = synchronized(lock) {
        // Strict for the backup: a record that cannot be opened right now throws instead of exporting as empty.
        if (org.ecangi.agent.iaaa.deepmemory.SecureJson.storedBytes(file) != null) JSONObject(org.ecangi.agent.iaaa.deepmemory.SecureJson.text(file) ?: "{}") else JSONObject(legacyRead(strict = true).toString())
    }

    /** EAG-014 restore: adds only days this phone has no record of; a day already here is kept (no double counting). */
    fun mergeDays(incoming: Map<LocalDate, Day>): Int = synchronized(lock) {
        val all = read(forWrite = true)
        var added = 0
        incoming.forEach { (day, d) ->
            if (!all.has(day.toString())) {
                all.put(day.toString(), JSONObject().put("calls", d.calls).put("input", d.input).put("cached", d.cached).put("output", d.output))
                added++
            }
        }
        if (added > 0) writeAll(all)
        added
    }

    /** R7.1: [complete] = the ledger was read and nothing was lost for [day]; an unreadable or reset ledger is not a measured zero. */
    data class Measured(val day: Day?, val complete: Boolean, val reason: String = "")

    fun measuredDay(day: LocalDate, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): Measured = synchronized(lock) {
        val stored = try { org.ecangi.agent.iaaa.deepmemory.SecureJson.storedBytes(file) != null }
            catch (e: org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) { return Measured(null, false, "usage ledger unavailable or set aside") }
        if (stored && runCatching { org.ecangi.agent.iaaa.deepmemory.SecureJson.text(file) }.exceptionOrNull() is org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged)
            return Measured(null, false, "usage ledger cannot be opened right now (phone key unavailable)")
        if (stored && runCatching { JSONObject(org.ecangi.agent.iaaa.deepmemory.SecureJson.text(file)!!) }.isFailure ||
            !stored && file.exists() && runCatching { JSONObject(file.readText()) }.isFailure) {
            runCatching { read() }   // existing recovery: the damaged record is set aside, counting restarts
            return Measured(null, false, "usage ledger unreadable; set aside")
        }
        val since = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val resetToday = (org.ecangi.agent.iaaa.deepmemory.SecureJson.lastAsideAt(file) ?: 0L) >= since || file.parentFile?.listFiles()?.any { f -> f.name.startsWith(file.name + ".damaged-") &&
            (f.name.substringAfterLast('-').toLongOrNull() ?: 0) >= since } == true
        if (resetToday) Measured(day(day), false, "usage ledger was reset today; today's count is partial")
        else Measured(day(day), true)
    }

    fun day(day: LocalDate): Day? = synchronized(lock) { read() }.optJSONObject(day.toString())?.let {
        Day(it.optLong("calls"), it.optLong("input"), it.optLong("cached"), it.optLong("output"))
    }

    fun month(day: LocalDate): Day = synchronized(lock) { read() }.let { all ->
        all.keys().asSequence().filter { it.startsWith(day.toString().take(7)) }.mapNotNull { all.optJSONObject(it) }
            .fold(Day(0, 0, 0, 0)) { a, o -> Day(a.calls + o.optLong("calls"), a.input + o.optLong("input"), a.cached + o.optLong("cached"), a.output + o.optLong("output")) }
    }

    /** A damaged file is set aside (never overwritten) and counting starts again. */
    private fun read(forWrite: Boolean = false): JSONObject {
        // Unavailable or lost: shown as no count (never a crash); any write over it is refused centrally.
        val stored = try { org.ecangi.agent.iaaa.deepmemory.SecureJson.storedBytes(file) }
            catch (e: org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) { if (forWrite) throw e else return JSONObject() }
        if (stored != null) return runCatching { JSONObject(org.ecangi.agent.iaaa.deepmemory.SecureJson.text(file) ?: "{}") }.getOrElse {
            // Key unavailable right now: shown as no count (never a crash); a write over it is refused by the vault.
            if (it is org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) { if (forWrite) throw it else return JSONObject() }
            org.ecangi.agent.iaaa.deepmemory.SecureJson.setAsideStored(file); JSONObject()
        }
        return legacyRead(forWrite = forWrite)
    }

    private fun legacyRead(forWrite: Boolean = false, strict: Boolean = false): JSONObject =
        if (!org.ecangi.agent.iaaa.deepmemory.SecureJson.legacyReadable(file) || !file.exists()) JSONObject()
        else runCatching { JSONObject(file.readText()) }.getOrElse {
            // A backup must not misrepresent unreadable records as empty, even if recovery could set them aside.
            if (strict) throw org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged("usage ledger unreadable")
            val kept = runCatching {
                renameDamaged(file, File(file.path + ".damaged-" + StorageRecovery.freeTime(file, ".damaged-")))
            }.getOrDefault(false)
            if (!kept && forWrite)
                throw org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged("usage ledger could not be preserved")
            JSONObject()
        }

    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        fun count(reply: String?) { runCatching { reply?.let(::parseUsage)?.let { add(LocalDate.now(), it) } } }
        val body = response.body
        // A reply that is still being written is counted at its end: reading it here first would hold back every word.
        if (body != null && StreamUsageTap.isStream(response))
            return response.newBuilder().body(StreamUsageTap(body, ::count)).build()
        runCatching { response.peekBody(8_000_000).string() }.getOrNull().let(::count)
        return response
    }
}
