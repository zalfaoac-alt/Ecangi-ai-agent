package org.ecangi.agent.iaaa

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.spend.StreamUsageTap
import org.json.JSONObject
import org.json.JSONArray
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

    data class Day(val calls: Long, val input: Long, val cached: Long, val output: Long, val partial: Boolean = false)

    companion object {
        // An older generation may have lost entire days, not merely counters in surviving rows.
        internal const val HISTORY_INCOMPLETE = "_history_incomplete"

        private fun nonnegative(value: Any?): Long? = when (value) {
            is Int -> value.toLong().takeIf { it >= 0 }
            is Long -> value.takeIf { it >= 0 }
            else -> null
        }

        fun parseUsage(body: String): Day? = runCatching {
            val usage = JSONObject(body).optJSONObject("usage") ?: return null
            val input = nonnegative(usage.opt("prompt_tokens")) ?: return null
            val output = nonnegative(usage.opt("completion_tokens")) ?: return null
            val cached = if (!usage.has("prompt_cache_hit_tokens")) 0L
                else nonnegative(usage.opt("prompt_cache_hit_tokens")) ?: return null
            if (cached > input) return null
            Day(1, input, cached, output)
        }.getOrNull()

        fun parseBalance(body: String): String? = runCatching {
            val info = JSONObject(body).getJSONArray("balance_infos").getJSONObject(0)
            info.getString("total_balance") + " " + info.optString("currency", "USD")
        }.getOrNull()

        /** "12 طلباً · 48 ألف رمز" style line, in thousands of tokens. */
        fun line(d: Day?): String {
            if (d == null) return "0"
            if (d.partial || d.cached > d.input) return tr("عداد الاستهلاك غير مكتمل")
            if (d.calls == 0L) return "0"
            val input = java.math.BigInteger.valueOf(d.input)
            val tokens = (input + java.math.BigInteger.valueOf(d.output) + java.math.BigInteger.valueOf(500)) /
                java.math.BigInteger.valueOf(1000)
            val cache = java.math.BigInteger.valueOf(d.cached) * java.math.BigInteger.valueOf(100) /
                java.math.BigInteger.valueOf(maxOf(1, d.input))
            return tr("%s طلب · %s ألف رمز (%s% من التخزين المؤقت)", d.calls, tokens, cache)
        }

        fun balance(key: String): String? = runCatching {
            val client = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build()
            client.newCall(Request.Builder().url("https://api.deepseek.com/user/balance").header("Authorization", "Bearer $key").build())
                .execute().use { r -> parseBalance(r.body?.string().orEmpty()) }
        }.getOrNull()
    }

    /** In-flight identities are local write-ahead evidence, not measured calls or tokens. */
    private data class Entry(val day: Day, val pending: Set<String> = emptySet(), val provisional: Boolean = false) {
        fun measured(): Day = day.copy(partial = day.partial || pending.isNotEmpty())
    }

    private fun row(d: Day): JSONObject = JSONObject().put("calls", d.calls).put("input", d.input)
        .put("cached", d.cached).put("output", d.output).apply { if (d.partial) put("partial", true) }

    private fun row(entry: Entry): JSONObject = row(entry.day).apply {
        if (entry.pending.isNotEmpty()) put("pending", JSONArray(entry.pending.toList()))
        if (entry.provisional) put("provisional", true)
    }

    private fun entry(row: JSONObject): Entry? {
        val calls = nonnegative(row.opt("calls")) ?: return null
        val input = nonnegative(row.opt("input")) ?: return null
        val cached = nonnegative(row.opt("cached")) ?: return null
        val output = nonnegative(row.opt("output")) ?: return null
        val partial = if (row.has("partial")) row.opt("partial") as? Boolean ?: return null else false
        val pending = linkedSetOf<String>()
        if (row.has("pending")) {
            val ids = row.optJSONArray("pending") ?: return null
            for (i in 0 until ids.length()) {
                val id = ids.opt(i) as? String ?: return null
                if (id.isBlank() || !pending.add(id)) return null
            }
        }
        val provisional = if (row.has("provisional")) row.opt("provisional") as? Boolean ?: return null else false
        val day = Day(calls, input, cached, output, partial)
        if (provisional && (day != Day(0, 0, 0, 0) || pending.isEmpty())) return null
        return Entry(day, pending, provisional)
    }

    private fun numbers(row: JSONObject): Day? = entry(row)?.measured()

    private fun previous(all: JSONObject, day: LocalDate): Entry =
        if (!all.has(day.toString())) Entry(Day(0, 0, 0, 0))
        else all.optJSONObject(day.toString())?.let(::entry)
            ?: throw org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged("invalid usage counts")

    private fun sum(a: Day, b: Day): Day = Day(Math.addExact(a.calls, b.calls),
        Math.addExact(a.input, b.input), Math.addExact(a.cached, b.cached), Math.addExact(a.output, b.output),
        a.partial || b.partial || a.cached > a.input || (b.cached > b.input && a.input > a.cached))

    fun add(day: LocalDate, d: Day): Unit = synchronized(lock) {
        require(listOf(d.calls, d.input, d.cached, d.output).all { it >= 0 }) { "invalid usage counts" }
        val all = read(forWrite = true)
        val old = previous(all, day)
        all.put(day.toString(), row(old.copy(day = sum(old.day, d), provisional = false)))
        writeAll(all)
    }

    private data class Attempt(val day: LocalDate, val id: String)

    /** Persist uncertainty BEFORE crossing the transport boundary; if storage is unavailable, never dispatch. */
    private fun begin(): Attempt = synchronized(lock) {
        val attempt = Attempt(LocalDate.now(), java.util.UUID.randomUUID().toString())
        val all = read(forWrite = true)
        val old = previous(all, attempt.day)
        val provisional = old.provisional || !all.has(attempt.day.toString())
        all.put(attempt.day.toString(), row(old.copy(pending = old.pending + attempt.id, provisional = provisional)))
        writeAll(all)
        attempt
    }

    /** A single atomic write both settles this exact attempt and preserves all other unresolved attempts. */
    private fun settle(attempt: Attempt, measured: Day? = null, uncertain: Boolean = false) = synchronized(lock) {
        val all = read(forWrite = true)
        val old = previous(all, attempt.day)
        check(attempt.id in old.pending) { "usage attempt no longer recorded" }
        val next = measured?.let { sum(old.day, it) } ?: old.day
        val remaining = old.pending - attempt.id
        val provisional = old.provisional && measured == null && !uncertain
        if (provisional && remaining.isEmpty()) {
            // Confirmed HTTP refusal: remove only the placeholder this meter created for an absent day.
            all.remove(attempt.day.toString())
        } else all.put(attempt.day.toString(), row(Entry(next.copy(partial = next.partial || uncertain),
            remaining, provisional)))
        writeAll(all)
    }

    private fun writeAll(all: JSONObject) {
        if (org.ecangi.agent.iaaa.deepmemory.SecureJson.isRouted(file)) { org.ecangi.agent.iaaa.deepmemory.SecureJson.write(file, all.toString()); return }
        StorageRecovery.writeAtomically(file, all.toString())
    }

    internal data class PortableUsage(val days: JSONObject, val historyIncomplete: Boolean)

    /** Only an authenticated owner restore may repair a still-readable older generation.
     * The vault retains both original ciphertexts; uncertainty is recorded in the same atomic write. */
    internal fun prepareOwnerRestore() = synchronized(lock) {
        check(SecureJson.restoreCaller()) { "usage recovery requires owner restore" }
        if (!SecureJson.isRouted(file)) return@synchronized
        var body: String? = null
        val status = SecureJson.readWithStatus(file) { body = it }
        if (status != SecureJson.ReadStatus.PREVIOUS) return@synchronized
        val old = JSONObject(checkNotNull(body))
        historyIncomplete(old)
        old.keys().asSequence().filter { it != HISTORY_INCOMPLETE }.toList().forEach { key ->
            checkNotNull(runCatching { LocalDate.parse(key) }.getOrNull()) { "invalid usage day" }
            val value = old.optJSONObject(key)?.let(::entry)
                ?: throw SecureJson.Damaged("invalid usage counts")
            old.put(key, row(value.copy(day = value.day.copy(partial = true), provisional = false)))
        }
        old.put(HISTORY_INCOMPLETE, true)
        writeAll(old)
        check(exportSnapshot().historyIncomplete) { "usage recovery was not persisted" }
    }

    private fun historyIncomplete(all: JSONObject): Boolean {
        if (!all.has(HISTORY_INCOMPLETE)) return false
        if (all.opt(HISTORY_INCOMPLETE) != true) throw SecureJson.Damaged("invalid usage recovery marker")
        return true
    }

    /** EAG-014: every recorded day, for the owner's encrypted backup. */
    fun exportDays(): JSONObject = exportSnapshot().days

    internal fun exportSnapshot(): PortableUsage = synchronized(lock) {
        // Strict for the backup: a record that cannot be opened right now throws instead of exporting as empty.
        val all = if (org.ecangi.agent.iaaa.deepmemory.SecureJson.storedBytes(file) != null)
            readCurrentUsage(strict = true) else JSONObject(legacyRead(strict = true).toString())
        val exported = JSONObject()
        val incomplete = historyIncomplete(all)
        all.keys().asSequence().filter { it != HISTORY_INCOMPLETE }.forEach { key ->
            val storedRow = all.optJSONObject(key)
            val value = storedRow?.let(::entry)
                ?: throw org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged("invalid usage counts")
            // A backup cannot later settle a live attempt on this device. Export the measured counts and uncertainty,
            // not the local in-flight identity. Existing format remains readable in older restores.
            val measured = value.measured()
            exported.put(key, row(measured.copy(partial = measured.partial || measured.cached > measured.input)))
        }
        PortableUsage(exported, incomplete)
    }

    /** EAG-014 restore: adds only days this phone has no record of; a day already here is kept (no double counting). */
    fun mergeDays(incoming: Map<LocalDate, Day>): Int = mergeDays(incoming, false)

    internal fun mergeDays(incoming: Map<LocalDate, Day>, incomplete: Boolean): Int = synchronized(lock) {
        val all = read(forWrite = true)
        var added = 0
        incoming.forEach { (day, d) ->
            if (!all.has(day.toString())) {
                require(listOf(d.calls, d.input, d.cached, d.output).all { it >= 0 }) { "invalid usage counts" }
                all.put(day.toString(), row(d))
                added++
            }
        }
        val markerAdded = incomplete && !historyIncomplete(all)
        if (markerAdded) all.put(HISTORY_INCOMPLETE, true)
        if (added > 0 || markerAdded) writeAll(all)
        added
    }

    /** R7.1: [complete] = the ledger was read and nothing was lost for [day]; an unreadable or reset ledger is not a measured zero. */
    data class Measured(val day: Day?, val complete: Boolean, val reason: String = "")

    private data class MeasurementSnapshot(val data: JSONObject?, val previous: Boolean = false)

    /** A measurement is a single parsed snapshot; a recovered older generation cannot certify completeness. */
    private fun measurementSnapshot(): MeasurementSnapshot = try {
        val stored = SecureJson.storedBytes(file)
        when {
            stored != null -> {
                var text: String? = null
                val status = SecureJson.readWithStatus(file) { text = it }
                val data = text?.let { body -> runCatching { JSONObject(body) }.getOrElse {
                    SecureJson.setAsideStored(file)
                    null
                } }
                MeasurementSnapshot(data, status == SecureJson.ReadStatus.PREVIOUS)
            }
            !SecureJson.legacyReadable(file) -> MeasurementSnapshot(JSONObject())
            file.exists() -> MeasurementSnapshot(runCatching { JSONObject(file.readText()) }.getOrElse {
                // Preserve malformed legacy data exactly as before, but do not publish a measured zero.
                renameDamaged(file, File(file.path + ".damaged-" + StorageRecovery.freeTime(file, ".damaged-")))
                null
            })
            file.parentFile?.let { it.exists() && !it.isDirectory } == true -> MeasurementSnapshot(null)
            else -> MeasurementSnapshot(JSONObject())
        }
    } catch (e: Exception) { MeasurementSnapshot(null) }

    /** A loss at or after the start of a period makes its historic total potentially incomplete. */
    private fun resetSince(since: Long): Boolean = runCatching {
        val vaultLoss = SecureJson.lastAsideAt(file)
        val parent = file.parentFile
        val files = parent?.listFiles()
        val prefix = file.name + ".damaged-"
        (vaultLoss != null && vaultLoss >= since) ||
            (parent != null && parent.exists() && files == null) ||
            files.orEmpty().any { f ->
                f.name.startsWith(prefix) &&
                    f.name.removePrefix(prefix).takeWhile(Char::isDigit).toLongOrNull()?.let { it >= since } == true
            }
    }.getOrDefault(true)

    private fun measure(snapshot: MeasurementSnapshot, day: LocalDate, zone: java.time.ZoneId): Measured {
        val all = snapshot.data
        if (all == null) return Measured(null, false, "usage ledger unavailable or set aside")
        val since = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val parsed = all.optJSONObject(day.toString())?.let(::numbers)
        return if (snapshot.previous || runCatching { historyIncomplete(all) }.getOrDefault(true))
            Measured(parsed, false, "usage ledger recovered from an older generation; count is partial")
        else if (resetSince(since)) Measured(parsed, false, "usage ledger was reset today; today's count is partial")
        else if (all.has(day.toString()) && (parsed == null || parsed.partial || parsed.cached > parsed.input))
            Measured(parsed, false, "usage counts incomplete or invalid")
        else Measured(parsed, true)
    }

    fun measuredDay(day: LocalDate, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): Measured = synchronized(lock) {
        measure(measurementSnapshot(), day, zone)
    }

    /** Today and month displayed together use the same snapshot, never two different decryptions. */
    fun measuredPeriod(day: LocalDate, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): Pair<Measured, Day> =
        synchronized(lock) {
            val all = measurementSnapshot()
            val current = measure(all, day, zone)
            val monthly = monthFrom(all, day, zone)
            current to if (current.complete) monthly else monthly.copy(partial = true)
        }

    /** Stored evidence includes a partial marker even when no reply arrived; a cancelled reply is not a measured call. */
    internal fun recordedDay(day: LocalDate): Day? = synchronized(lock) { read().optJSONObject(day.toString())?.let(::numbers) }

    fun day(day: LocalDate): Day? = recordedDay(day)?.takeUnless {
        it.partial && it.calls == 0L && it.input == 0L && it.cached == 0L && it.output == 0L
    }

    private fun monthFrom(snapshot: MeasurementSnapshot, day: LocalDate, zone: java.time.ZoneId): Day {
        val all = snapshot.data
        if (all == null) return Day(0, 0, 0, 0, partial = true)
        val since = day.withDayOfMonth(1).atStartOfDay(zone).toInstant().toEpochMilli()
        var total = Day(0, 0, 0, 0, partial = snapshot.previous || resetSince(since) ||
            runCatching { historyIncomplete(all) }.getOrDefault(true))
        all.keys().asSequence().filter { it.startsWith(day.toString().take(7)) }.forEach { key ->
            val count = all.optJSONObject(key)?.let(::numbers)
            total = if (count == null) total.copy(partial = true)
                else runCatching { sum(total, count.copy(partial = count.partial || count.cached > count.input)) }
                    .getOrElse { total.copy(partial = true) }
        }
        return total
    }

    fun month(day: LocalDate): Day = synchronized(lock) {
        monthFrom(measurementSnapshot(), day, java.time.ZoneId.systemDefault())
    }

    /** An older ciphertext is readable evidence, not a complete ledger. Do not replace or export it
     * as a complete generation: unknown lost days cannot be represented by marking only known rows. */
    private fun readCurrentUsage(strict: Boolean): JSONObject {
        var body: String? = null
        val status = SecureJson.readWithStatus(file) { body = it }
        if (strict && (status == SecureJson.ReadStatus.PREVIOUS || status == SecureJson.ReadStatus.SET_ASIDE))
            throw SecureJson.Damaged("usage ledger recovery is incomplete")
        return JSONObject(body ?: "{}").also { historyIncomplete(it) }
    }

    /** A damaged file is set aside (never overwritten) and counting starts again. */
    private fun read(forWrite: Boolean = false): JSONObject {
        // Unavailable or lost: shown as no count (never a crash); any write over it is refused centrally.
        val stored = try { org.ecangi.agent.iaaa.deepmemory.SecureJson.storedBytes(file) }
            catch (e: org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) { if (forWrite) throw e else return JSONObject() }
        if (stored != null) return runCatching { readCurrentUsage(strict = forWrite) }.getOrElse {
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
        val attempt = try { begin() }
        catch (failure: Exception) {
            // Local accounting failure is not a provider outage: no retry or fallback may bypass it.
            throw ProviderFailure.Unavailable("usage ledger unavailable before dispatch").apply { initCause(failure) }
        }
        val response = try { chain.proceed(chain.request()) }
        catch (failure: org.ecangi.agent.iaaa.spend.SpendMeter.BudgetReached) {
            // The downstream SpendInterceptor rejects before transport. Resolve just this attempt as not sent.
            // If settlement fails, the durable pending record remains conservative; never erase other uncertainty.
            runCatching { settle(attempt) }
            throw failure
        } catch (failure: java.io.IOException) {
            // If this write fails, the already durable pending identity still marks the day as incomplete.
            runCatching { settle(attempt, uncertain = true) }
            throw failure
        }
        fun count(reply: String?) {
            if (!response.isSuccessful) {
                // Preserve the existing HTTP refusal accounting rule (no successful call counted).
                runCatching { settle(attempt) }
                return
            }
            val parsed = reply?.let(::parseUsage)
            runCatching { settle(attempt, parsed, uncertain = parsed == null) }
            // Failed settlement must leave the pre-dispatch evidence, never erase it or fabricate usage.
        }
        val body = response.body
        // A reply that is still being written is counted at its end: reading it here first would hold back every word.
        if (body != null && StreamUsageTap.isStream(response))
            return response.newBuilder().body(StreamUsageTap(body, ::count)).build()
        runCatching { response.peekBody(8_000_000).string() }.getOrNull().let(::count)
        return response
    }
}
