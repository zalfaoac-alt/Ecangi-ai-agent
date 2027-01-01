package org.ecangi.agent.iaaa

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.spend.StreamUsageTap
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import org.ecangi.agent.iaaa.UsageLedgerCodec.Entry
import org.ecangi.agent.iaaa.UsageLedgerCodec.MeasurementSnapshot
import org.ecangi.agent.iaaa.UsageLedgerCodec.row
import org.ecangi.agent.iaaa.UsageLedgerCodec.entry
import org.ecangi.agent.iaaa.UsageLedgerCodec.numbers
import org.ecangi.agent.iaaa.UsageLedgerCodec.previous
import org.ecangi.agent.iaaa.UsageLedgerCodec.sum
import org.ecangi.agent.iaaa.UsageLedgerCodec.historyIncomplete
import org.ecangi.agent.iaaa.UsageLedgerCodec.measure
import org.ecangi.agent.iaaa.UsageLedgerCodec.monthFrom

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

        fun parseUsage(body: String): Day? = UsageResponseCodec.parseUsage(body)
        fun parseBalance(body: String): String? = UsageResponseCodec.parseBalance(body)
        fun line(d: Day?): String = UsageResponseCodec.line(d)

        fun balance(key: String): String? = runCatching {
            val client = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build()
            client.newCall(Request.Builder().url("https://api.deepseek.com/user/balance").header("Authorization", "Bearer $key").build())
                .execute().use { r -> parseBalance(r.body?.string().orEmpty()) }
        }.getOrNull()
    }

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
        repairOlderGeneration()   // a readable older count must never keep Eagle from answering
        val attempt = Attempt(LocalDate.now(), java.util.UUID.randomUUID().toString())
        val all = read(forWrite = true)
        val old = previous(all, attempt.day)
        val provisional = old.provisional || !all.has(attempt.day.toString())
        all.put(attempt.day.toString(), row(old.copy(pending = old.pending + attempt.id, provisional = provisional)))
        writeAll(all)
        attempt
    }

    /** A single atomic write both settles this exact attempt and preserves all other unresolved attempts. */
    private fun settle(attempt: Attempt?, measured: Day? = null, uncertain: Boolean = false) = synchronized(lock) {
        if (attempt == null) return@synchronized   // marked beside the record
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
        if (SecureJson.isRouted(file)) { org.ecangi.agent.iaaa.deepmemory.SecureJson.write(file, all.toString()); return }
        StorageRecovery.writeAtomically(file, all.toString())
    }

    internal data class PortableUsage(val days: JSONObject, val historyIncomplete: Boolean)

    /** Only an authenticated owner restore may repair a still-readable older generation.
     * The vault retains both original ciphertexts; uncertainty is recorded in the same atomic write. */
    internal fun prepareOwnerRestore() = synchronized(lock) {
        check(SecureJson.restoreCaller()) { "usage recovery requires owner restore" }
        repairOlderGeneration()
    }

    /** The newest copy is damaged and the one before it opens: the counts go on from it, and the history says for good that
     * something is missing. */
    private fun repairOlderGeneration() {
        if (!SecureJson.isRouted(file)) return
        var body: String? = null
        val status = SecureJson.readWithStatus(file) { body = it }
        if (status != SecureJson.ReadStatus.PREVIOUS) return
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
            files.orEmpty().any { f -> (UsageUncounted.time(file, f) ?: -1) >= since ||
                f.name.startsWith(prefix) &&
                    f.name.removePrefix(prefix).takeWhile(Char::isDigit).toLongOrNull()?.let { it >= since } == true
            }
    }.getOrDefault(true)

    fun measuredDay(day: LocalDate, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): Measured = synchronized(lock) {
        measure(measurementSnapshot(), day, zone, ::resetSince)
    }

    /** Today and month displayed together use the same snapshot, never two different decryptions. */
    fun measuredPeriod(day: LocalDate, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): Pair<Measured, Day> =
        synchronized(lock) {
            val all = measurementSnapshot()
            val current = measure(all, day, zone, ::resetSince)
            val monthly = monthFrom(all, day, zone, ::resetSince)
            current to if (current.complete) monthly else monthly.copy(partial = true)
        }

    /** Stored evidence includes a partial marker even when no reply arrived; a cancelled reply is not a measured call. */
    internal fun recordedDay(day: LocalDate): Day? = synchronized(lock) { read().optJSONObject(day.toString())?.let(::numbers) }

    fun day(day: LocalDate): Day? = recordedDay(day)?.takeUnless {
        it.partial && it.calls == 0L && it.input == 0L && it.cached == 0L && it.output == 0L
    }

    fun month(day: LocalDate): Day = synchronized(lock) {
        monthFrom(measurementSnapshot(), day, java.time.ZoneId.systemDefault(), ::resetSince)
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
        catch (refused: SecureJson.Damaged) {
            // Memory takes no writes now: the missing count is marked beside it, and he still gets his answer.
            if (runCatching { UsageUncounted.mark(file) }.isFailure)
                throw ProviderFailure.Unavailable(UsageUncounted.refused()).apply { initCause(refused) }
            null
        } catch (failure: Exception) {
            // Local accounting failure is not a provider outage: no retry or fallback may bypass it.
            throw ProviderFailure.Unavailable(UsageUncounted.refused()).apply { initCause(failure) }
        }
        val response = try { chain.proceed(chain.request()) }
        catch (failure: org.ecangi.agent.iaaa.spend.SpendMeter.BudgetReached) {
            // Rejected before transport: only this attempt is settled as not sent; a failed settlement stays pending.
            runCatching { settle(attempt) }
            throw failure
        } catch (failure: java.io.IOException) {
            // If this write fails, the already durable pending identity still marks the day as incomplete.
            runCatching { settle(attempt, uncertain = true) }
            throw failure
        }
        fun count(reply: String?) {
            if (!response.isSuccessful) {
                runCatching { settle(attempt) }   // an HTTP refusal is no counted call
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
