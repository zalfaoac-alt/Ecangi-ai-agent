package org.ecangi.agent.iaaa.research

import java.io.File
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import org.ecangi.agent.iaaa.StrictJson
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.requireDispatchAuthority
import org.json.JSONArray
import org.json.JSONObject

/**
 * Device-local, sealed, bounded event history for deterministic research replay.
 * Pending means the external effect may have happened: never automatically replay that operation.
 * Only the current generation is accepted; a previous snapshot is NOT a valid dispatch ledger.
 */
internal class BackgroundResearchJournal(
    private val file: File, private val taskId: String, private val version: String,
    private val owns: () -> Boolean
) {
    class Blocked(val code: String) : CancellationException(code)
    private data class Entry(val operation: String, val inputHash: String, val result: String?)

    companion object {
        private val lock = Any()
        private const val MAX_EVENTS = 128
        private const val MAX_BYTES = 8 * 1024 * 1024
        private const val SCHEMA = 1
        private val hex = Regex("[0-9a-f]{64}")
        private val operationName = Regex("[A-Z][A-Za-z0-9_:-]{0,79}")
    }

    /** Only a newly authorized task initializes its unique file, before scheduling. Never reset an existing journal. */
    fun initialize() = synchronized(lock) {
        if (file.exists()) {
            read()
        } else {
            if (listOf(".prev", ".tmp", ".prev.tmp").any { File(file.path + it).exists() })
                throw Blocked("RESEARCH_JOURNAL_MISSING")
            write(emptyList())
        }
    }

    fun cursor() = Cursor()

    inner class Cursor {
        private var at = 0

        suspend fun perform(operation: String, input: String, execute: suspend () -> String): String {
            requireDispatchAuthority()
            requireOwner()
            checkJournal(operationName.matches(operation), "RESEARCH_OPERATION_INVALID")
            val hash = digest(input)
            val saved = synchronized(lock) {
                requireOwner()
                val rows = read()
                val existing = rows.getOrNull(at)
                if (existing != null) {
                    checkJournal(existing.operation == operation && existing.inputHash == hash, "RESEARCH_REPLAY_MISMATCH")
                    existing.result ?: throw Blocked("RESEARCH_OUTCOME_UNKNOWN")
                } else {
                    checkJournal(at == rows.size && rows.size < MAX_EVENTS, "RESEARCH_JOURNAL_LIMIT")
                    write(rows + Entry(operation, hash, null))
                    null
                }
            }
            requireDispatchAuthority()
            requireOwner()
            val result = if (saved != null) saved else {
                val fresh = invokeUncertainExternal(execute)
                requireDispatchAuthority()
                requireOwner()
                synchronized(lock) {
                    requireOwner()
                    val rows = read()
                    checkJournal(rows.size == at + 1 && rows.last() == Entry(operation, hash, null), "RESEARCH_REPLAY_MISMATCH")
                    write(rows.dropLast(1) + Entry(operation, hash, fresh))
                }
                fresh
            }
            at++
            return result
        }

        /** Normal completion must account for the entire durable history, not just the prefix requested. */
        suspend fun assertExhausted() {
            requireDispatchAuthority()
            synchronized(lock) {
                requireOwner()
                val rows = read()
                checkJournal(rows.drop(at).none { it.result == null }, "RESEARCH_OUTCOME_UNKNOWN")
                checkJournal(at == rows.size, "RESEARCH_REPLAY_MISMATCH")
            }
            requireDispatchAuthority()
            requireOwner()
        }
    }

    private fun requireOwner() {
        if (!owns()) throw Blocked("RESEARCH_LEASE_REVOKED")
    }

    private fun digest(input: String): String =
        MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun read(): List<Entry> {
        val bytes = readBytes()
        checkJournal(!DeviceKey.onPhone || MemoryCrypto.isSealed(bytes), "RESEARCH_JOURNAL_UNSEALED")
        val parsed = runCatching { StrictJson.objectOrNull(SecureJson.decode(bytes)) }.getOrNull()
            ?: throw Blocked("RESEARCH_JOURNAL_UNREADABLE")
        checkJournal(parsed.opt("schema") == SCHEMA && parsed.opt("taskId") == taskId &&
            parsed.opt("version") == version, "RESEARCH_REPLAY_MISMATCH")
        val rows = parsed.optJSONArray("operations") ?: throw Blocked("RESEARCH_JOURNAL_UNREADABLE")
        checkJournal(rows.length() <= MAX_EVENTS, "RESEARCH_JOURNAL_LIMIT")
        return List(rows.length()) { index -> readEntry(rows, index) }
    }

    private fun readBytes(): ByteArray {
        checkJournal(file.isFile && !Files.isSymbolicLink(file.toPath()) &&
            file.length() in 1..MAX_BYTES.toLong(), "RESEARCH_JOURNAL_MISSING")
        return runCatching { file.readBytes() }.getOrElse { throw Blocked("RESEARCH_JOURNAL_UNREADABLE") }
    }

    private fun readEntry(rows: JSONArray, index: Int): Entry {
        val row = rows.optJSONObject(index) ?: throw Blocked("RESEARCH_JOURNAL_UNREADABLE")
        val operation = row.opt("operation") as? String
        val hash = row.opt("hash") as? String
        checkJournal(operation != null && operationName.matches(operation), "RESEARCH_JOURNAL_UNREADABLE")
        checkJournal(hash != null && hex.matches(hash), "RESEARCH_JOURNAL_UNREADABLE")
        val returned = row.opt("state") == "RETURNED" && row.opt("result") is String
        val pending = row.opt("state") == "PENDING" && index == rows.length() - 1 && row.isNull("result")
        checkJournal(returned || pending, "RESEARCH_JOURNAL_UNREADABLE")
        return Entry(checkNotNull(operation), checkNotNull(hash), if (returned) row.opt("result") as String else null)
    }

    private fun write(rows: List<Entry>) {
        val text = JSONObject().put("schema", SCHEMA).put("taskId", taskId).put("version", version)
            .put("operations", JSONArray(rows.map { entry ->
                JSONObject().put("operation", entry.operation).put("hash", entry.inputHash)
                    .put("state", if (entry.result == null) "PENDING" else "RETURNED")
                    .put("result", entry.result ?: JSONObject.NULL)
            })).toString()
        checkJournal(text.toByteArray(Charsets.UTF_8).size < MAX_BYTES, "RESEARCH_JOURNAL_LIMIT")
        try {
            SecureJson.write(file, text)
            FileChannel.open(file.absoluteFile.parentFile!!.toPath(), StandardOpenOption.READ).use { it.force(true) }
        } catch (_: Exception) { throw Blocked("RESEARCH_JOURNAL_UNWRITABLE") }
        checkJournal(read() == rows, "RESEARCH_JOURNAL_READBACK_MISMATCH")
    }
}

private fun checkJournal(valid: Boolean, code: String) {
    if (!valid) throw BackgroundResearchJournal.Blocked(code)
}

/** A thrown transport failure after reservation never proves the request did not happen. */
private suspend fun invokeUncertainExternal(execute: suspend () -> String): String =
    try { execute() } catch (e: CancellationException) { throw e }
    catch (_: Exception) { throw BackgroundResearchJournal.Blocked("RESEARCH_OUTCOME_UNKNOWN") }
