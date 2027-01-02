package org.ecangi.agent.iaaa.research

import java.io.File
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.StrictJson
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.provider.ProviderNotDispatched
import org.ecangi.agent.iaaa.requireDispatchAuthority
import org.json.JSONArray
import org.json.JSONObject

/**
 * Device-local, sealed event history for deterministic research replay. Long replies stand beside it
 * ([JournalReplies]), so that the length of a research is set by the research and not by this file. Pending means the
 * call may have gone out and its reply was lost. Every operation here only reads (the model, a web search, a page, a
 * sum), so asking again harms nothing and costs at most one more reply. It is asked again when the job runs again, at
 * most [MAX_TRIES] times; after that the owner decides ([allowAnotherTry]). Steps that run together ([ResearchLane])
 * each have their own place, fixed before any of them leaves the phone, so the order in which their replies arrive
 * changes nothing. A place whose step has not been asked yet is vacant. Only the current generation is accepted; a
 * previous snapshot is NOT a valid dispatch ledger.
 */
internal class BackgroundResearchJournal(
    private val file: File, private val taskId: String, private val version: String,
    private val owns: () -> Boolean
) {
    class Blocked(val code: String) : CancellationException(code)
    private data class Entry(val operation: String, val inputHash: String, val result: String?, val tries: Int = 1,
                             /** The name of a long reply, kept beside the history. */
                             val reply: String? = null) {
        val vacant get() = operation.isEmpty()
        val pending get() = !vacant && result == null && reply == null
        /** The model's service said no: true then, not for ever. */
        val refused get() = operation == "MODEL" && result != null &&
            StrictJson.objectOrNull(result)?.opt("kind") == BackgroundResearchReplay.UNAVAILABLE
    }

    companion object {
        private val lock = Any()
        private const val LONG = 1_000
        private const val SCHEMA = 1
        /** A call that never comes back must not be paid for without end. */
        internal const val MAX_TRIES = 4
        private val VACANT = Entry("", "", null, 0)
        /** Begun before an update that plans its steps otherwise: sound, but it cannot go on. */
        const val EARLIER_VERSION = "RESEARCH_EARLIER_VERSION"
        const val INTERRUPTED = "RESEARCH_INTERRUPTED"
        const val OUTCOME_UNKNOWN = "RESEARCH_OUTCOME_UNKNOWN"
        const val BUDGET = "RESEARCH_BUDGET_REACHED"
        const val CREDIT = "RESEARCH_CREDIT_ENDED"
        const val KEY = "RESEARCH_KEY_REFUSED"
        /** The service answered no, and would again: its words are for the health log, he is told that it stopped. */
        const val REFUSED = "RESEARCH_REQUEST_REFUSED"
        const val UNAVAILABLE = "RESEARCH_SERVICE_UNAVAILABLE"
        private val hex = Regex("[0-9a-f]{64}")
        private val operationName = Regex("[A-Z][A-Za-z0-9_:-]{0,79}")

        /** Its task is deleted: nothing of it may stay. Fails when a part could not go, so the task stays listed. */
        fun erase(file: File) = synchronized(lock) {
            listOf("", ".prev", ".tmp", ".prev.tmp").map { File(file.path + it) }
                .forEach { Files.deleteIfExists(it.toPath()) }
            JournalReplies(file).erase()
        }
    }

    private val replies = JournalReplies(file)

    private fun told(row: Entry): String? = row.result ?: row.reply?.let { replies.read(it) ?: throw Blocked(
        "RESEARCH_JOURNAL_UNREADABLE") }

    /** A refusal stays in the history itself, because it is recognised there. */
    private fun answered(row: Entry, text: String): Entry = row.copy(result = text).let { whole ->
        if (text.length <= LONG || whole.refused) whole
        else row.copy(reply = runCatching { replies.keep(text) }.getOrElse {
            throw Blocked("RESEARCH_JOURNAL_UNWRITABLE") })
    }

    /** Only a newly authorized task initializes its unique file, before scheduling. Never reset an existing journal. */
    fun initialize() = synchronized(lock) {
        if (file.exists()) {
            read()
        } else {
            if (!replies.isEmpty() || listOf(".prev", ".tmp", ".prev.tmp").any { File(file.path + it).exists() })
                throw Blocked("RESEARCH_JOURNAL_MISSING")
            write(emptyList())
        }
    }

    /**
     * The owner asked for the job to go on: a call that was given up, or that a service refused, may be asked
     * again.
     */
    fun allowAnotherTry() = synchronized(lock) {
        val rows = read()
        val tail = rows.size - rows.takeLastWhile { it.refused || it.vacant }.size
        val reopened = (tail until rows.size).firstOrNull { rows[it].refused }
        val kept = if (reopened == null) rows else rows.take(reopened) + rows[reopened].copy(result = null)
        val next = kept.map { if (it.pending) it.copy(tries = 0) else it }
        if (next != rows) write(next)
    }

    fun cursor() = Cursor()

    inner class Cursor {
        private var at = 0

        suspend fun perform(operation: String, input: String, execute: suspend () -> String): String {
            requireDispatchAuthority()
            requireOwner()
            checkJournal(operationName.matches(operation), "RESEARCH_OPERATION_INVALID")
            val hash = JournalReplies.digest(input)
            val place = place()
            val reserved = reserve(place, operation, hash)
            requireDispatchAuthority()
            requireOwner()
            val result = told(reserved) ?: run {
                val fresh = invokeUncertainExternal(reserved.tries, execute)
                requireDispatchAuthority()
                requireOwner()
                synchronized(lock) {
                    requireOwner()
                    val rows = read()
                    checkJournal(rows.getOrNull(place) == reserved, "RESEARCH_REPLAY_MISMATCH")
                    write(rows.replaced(place, answered(reserved, fresh)))
                }
                fresh
            }
            return result
        }

        /** Steps that run together own consecutive places, in the order they were planned. */
        private suspend fun place(): Int {
            val lane = currentCoroutineContext()[ResearchLane]
            return synchronized(this) {
                if (lane == null) at++
                else (lane.batch.base ?: at.also { lane.batch.base = it; at += lane.batch.size }) + lane.index
            }
        }

        /** The saved reply, or this operation written down as asked before it leaves the phone. */
        private fun reserve(place: Int, operation: String, hash: String): Entry = synchronized(lock) {
            requireOwner()
            val rows = read()
            val existing = rows.getOrNull(place)?.takeUnless { it.vacant }
            if (existing != null && !existing.pending) {
                checkJournal(existing.operation == operation && existing.inputHash == hash, "RESEARCH_REPLAY_MISMATCH")
                return@synchronized existing
            }
            val next = if (existing == null) {
                checkJournal(place - rows.size < ResearchLane.MOST, "RESEARCH_JOURNAL_LIMIT")
                Entry(operation, hash, null)
            } else {
                checkJournal(existing.operation == operation && existing.inputHash == hash, "RESEARCH_REPLAY_MISMATCH")
                checkJournal(existing.tries < MAX_TRIES, OUTCOME_UNKNOWN)
                existing.copy(tries = existing.tries + 1)
            }
            write((rows + List(maxOf(0, place + 1 - rows.size)) { VACANT }).replaced(place, next))
            next
        }

        /** Normal completion must account for the entire durable history, not just the prefix requested. */
        suspend fun assertExhausted() {
            requireDispatchAuthority()
            synchronized(lock) {
                requireOwner()
                val rows = read()
                checkJournal(rows.none { it.pending }, OUTCOME_UNKNOWN)
                checkJournal(rows.size <= at, "RESEARCH_REPLAY_MISMATCH")
            }
            requireDispatchAuthority()
            requireOwner()
        }
    }

    private fun requireOwner() {
        if (!owns()) throw Blocked("RESEARCH_LEASE_REVOKED")
    }

    private fun read(): List<Entry> {
        val bytes = readBytes()
        checkJournal(!DeviceKey.onPhone || MemoryCrypto.isSealed(bytes), "RESEARCH_JOURNAL_UNSEALED")
        val parsed = runCatching { StrictJson.objectOrNull(SecureJson.decode(bytes)) }.getOrNull()
            ?: throw Blocked("RESEARCH_JOURNAL_UNREADABLE")
        checkJournal(parsed.opt("schema") == SCHEMA && parsed.opt("taskId") == taskId, "RESEARCH_REPLAY_MISMATCH")
        checkJournal(parsed.opt("version") == version, EARLIER_VERSION)
        val rows = parsed.optJSONArray("operations") ?: throw Blocked("RESEARCH_JOURNAL_UNREADABLE")
        return List(rows.length()) { index -> readEntry(rows, index) }
    }

    private fun readBytes(): ByteArray {
        checkJournal(file.isFile && !Files.isSymbolicLink(file.toPath()) && file.length() > 0,
            "RESEARCH_JOURNAL_MISSING")
        return runCatching { file.readBytes() }.getOrElse { throw Blocked("RESEARCH_JOURNAL_UNREADABLE") }
    }

    private fun readEntry(rows: JSONArray, index: Int): Entry {
        val row = rows.optJSONObject(index) ?: throw Blocked("RESEARCH_JOURNAL_UNREADABLE")
        if (row.opt("state") == "VACANT" && row.length() == 1) return VACANT
        val operation = row.opt("operation") as? String
        val hash = row.opt("hash") as? String
        checkJournal(operation != null && operationName.matches(operation), "RESEARCH_JOURNAL_UNREADABLE")
        checkJournal(hash != null && hex.matches(hash), "RESEARCH_JOURNAL_UNREADABLE")
        val returned = row.opt("state") == "RETURNED" && row.opt("result") is String
        val reply = (row.opt("reply") as? String)?.takeIf { row.opt("state") == "KEPT" && hex.matches(it) }
        val pending = row.opt("state") == "PENDING" && rows.length() - index <= ResearchLane.MOST &&
            row.isNull("result")
        checkJournal(returned || pending || reply != null, "RESEARCH_JOURNAL_UNREADABLE")
        val tries = row.opt("tries") as? Int ?: 1
        checkJournal(tries in 0..MAX_TRIES, "RESEARCH_JOURNAL_UNREADABLE")
        return Entry(checkNotNull(operation), checkNotNull(hash), if (returned) row.opt("result") as String else null,
            tries, reply)
    }

    private fun write(rows: List<Entry>) {
        val text = JSONObject().put("schema", SCHEMA).put("taskId", taskId).put("version", version)
            .put("operations", JSONArray(rows.map { entry ->
                if (entry.vacant) JSONObject().put("state", "VACANT")
                else JSONObject().put("operation", entry.operation).put("hash", entry.inputHash)
                    .put("state", if (entry.pending) "PENDING" else if (entry.reply != null) "KEPT" else "RETURNED")
                    .put("reply", entry.reply ?: JSONObject.NULL)
                    .put("result", entry.result ?: JSONObject.NULL).put("tries", entry.tries)
            })).toString()
        try {
            SecureJson.write(file, text)
            FileChannel.open(file.absoluteFile.parentFile!!.toPath(), StandardOpenOption.READ).use { it.force(true) }
        } catch (_: Exception) { throw Blocked("RESEARCH_JOURNAL_UNWRITABLE") }
        checkJournal(read() == rows, "RESEARCH_JOURNAL_READBACK_MISMATCH")
    }
}

private fun <T> List<T>.replaced(at: Int, value: T): List<T> = mapIndexed { i, old -> if (i == at) value else old }

private fun checkJournal(valid: Boolean, code: String) {
    if (!valid) throw BackgroundResearchJournal.Blocked(code)
}

/** A thrown transport failure after reservation never proves the request did not happen: the job runs again later. */
private suspend fun invokeUncertainExternal(tries: Int, execute: suspend () -> String): String =
    try { execute() } catch (e: CancellationException) { throw e }
    catch (failure: Exception) {
        throw BackgroundResearchJournal.Blocked(waitsForOwner(failure) ?:
            if (tries < BackgroundResearchJournal.MAX_TRIES)
            BackgroundResearchJournal.INTERRUPTED else BackgroundResearchJournal.OUTCOME_UNKNOWN)
    }

/** A refusal that no further try can change: only he can (his limit, his credit, his key). Asked once, then said. */
internal fun waitsForOwner(failure: Throwable): String? = when {
    failure is org.ecangi.agent.iaaa.spend.SpendMeter.BudgetReached -> BackgroundResearchJournal.BUDGET
    failure is org.ecangi.agent.iaaa.DeepSeekKeyMissing -> BackgroundResearchJournal.KEY
    "HTTP 402" in failure.message.orEmpty() -> BackgroundResearchJournal.CREDIT
    Regex("HTTP (401|403)\\b").containsMatchIn(failure.message.orEmpty()) -> BackgroundResearchJournal.KEY
    Regex("HTTP (400|404|422)\\b").containsMatchIn(failure.message.orEmpty()) -> BackgroundResearchJournal.REFUSED
    failure is ProviderFailure.Uncertain || failure is ProviderNotDispatched -> null
    failure is ProviderFailure.Unavailable -> BackgroundResearchJournal.UNAVAILABLE
    else -> null
}
