package org.ecangi.agent.iaaa.selfcheck

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import org.json.JSONObject

/** Pass context.noBackupFilesDir/... in production. Only the recorder can produce persisted rows. */
internal class TurnTraceStore(private val directory: File, private val now: () -> Long = System::currentTimeMillis) {
    internal data class Pending(val startedAt: Long, val turn: UUID)

    /** A process death leaves a visible incomplete record instead of erasing the turn. */
    fun begin(trace: TurnTrace): Pending = synchronized(LOCK) {
        Pending(now(), trace.turnId).also {
            write(it, trace.finish(null, null, null, null, 0, terminal = false))
        }
    }

    fun record(trace: TurnTrace, mode: String?, current: Boolean?, language: String?, error: String?, duration: Long,
               pending: Pending? = null, terminal: Boolean = true) = synchronized(LOCK) {
        val target = pending ?: Pending(now(), trace.turnId)
        require(target.turn == trace.turnId) { "Trace identity changed" }
        write(target, trace.finish(mode, current, language, error, duration, terminal))
        retained(now())
        Unit
    }

    private fun write(target: Pending, row: JSONObject) {
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory)
            throw java.io.IOException("Turn trace directory unavailable")
        val temporary = Files.createTempFile(directory.toPath(), ".trace-", ".part")
        try {
            Files.write(temporary, row.toString().toByteArray(Charsets.UTF_8))
            Files.move(temporary, directory.resolve("${target.startedAt}-${target.turn}.json").toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    fun incidents(): List<JSONObject> = rows(now(), prune = true).filter { it.opt("incident") == true }

    fun week(at: Long): List<JSONObject> = rows(at, prune = false).filter { it.opt("purpose") != SelfCheckBoundary.PURPOSE }

    private fun rows(checkedAt: Long, prune: Boolean): List<JSONObject> = synchronized(LOCK) {
        val files = try { retained(checkedAt, prune) }
        catch (_: IOException) { return@synchronized listOf(unavailable(checkedAt)) }
        catch (_: SecurityException) { return@synchronized listOf(unavailable(checkedAt)) }
        files.map(::read)
    }

    private fun unavailable(at: Long) = JSONObject()
        .put("gen_ai.operation.name", "invoke_agent").put("incident", true)
        .put("trace_complete", false).put("evidence_status", "INSUFFICIENT_EVIDENCE")
        .put("error.type", "TRACE_STORE_UNAVAILABLE").put("when.utc.ms", at)

    private fun read(file: File): JSONObject {
        fun insufficient(code: String) = JSONObject()
            .put("gen_ai.operation.name", "invoke_agent").put("incident", true)
            .put("trace_complete", false).put("evidence_status", "INSUFFICIENT_EVIDENCE")
            .put("error.type", code).put("when.utc.ms", file.name.substringBefore('-').toLongOrNull())
        if (file.length() !in 2..MAX_BYTES) return insufficient("CORRUPT_TRACE")
        val row = try { JSONObject(file.readText(Charsets.UTF_8)) }
            catch (_: java.io.IOException) { return insufficient("TRACE_UNREADABLE") }
            catch (_: org.json.JSONException) { return insufficient("CORRUPT_TRACE") }
        if (row.opt("trace_version") != TurnTrace.SCHEMA ||
            row.opt("otel_semconv_revision") != TurnTrace.OTEL_GENAI_REVISION ||
            row.opt("turn_id") != file.name.substringAfter('-').removeSuffix(".json") ||
            row.opt("gen_ai.operation.name") != "invoke_agent") return insufficient("TRACE_HEADER_INVALID")
        val spans = row.optJSONArray("spans") ?: return insufficient("TRACE_SEQUENCE_INVALID")
        val callIds = mutableSetOf<String>()
        for (index in 0 until spans.length()) {
            val event = spans.optJSONObject(index) ?: return insufficient("TRACE_SEQUENCE_INVALID")
            if (event.opt("event_index") != index) return insufficient("TRACE_SEQUENCE_INVALID")
            when (event.opt("gen_ai.operation.name")) {
                "chat" -> Unit
                "execute_tool" -> {
                    val id = event.optString("gen_ai.tool.call.id")
                    if (id != "call-${callIds.size + 1}" || !callIds.add(id))
                        return insufficient("TRACE_SEQUENCE_INVALID")
                }
                else -> return insufficient("TRACE_SEQUENCE_INVALID")
            }
        }
        if (row.opt("trace_complete") != true) return insufficient("TRACE_INCOMPLETE")
            .put("purpose", row.optString("purpose"))
        val eventCount = row.opt("event_count") as? Number
        if (eventCount?.toLong() != spans.length().toLong()) return insufficient("TRACE_SEQUENCE_INVALID")
        return row
    }

    private fun retained(time: Long, prune: Boolean = true): List<File> {
        if (Files.notExists(directory.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) return emptyList()
        val listed = directory.listFiles() ?: throw IOException("Trace history could not be listed.")
        val entries = listed.mapNotNull { file ->
            val stamp = NAME.matchEntire(file.name)?.groupValues?.get(1)?.toLongOrNull()
            if (!file.isFile || stamp == null) null
            else if (stamp < time - WEEK || stamp > time) { if (prune) file.delete(); null }
            else stamp to file
        }.sortedByDescending { it.first }
        if (prune) entries.drop(MAX_FILES).forEach { (_, file) -> file.delete() }
        return entries.take(MAX_FILES).map { it.second }
    }

    companion object {
        private val LOCK = Any()
        private const val WEEK = 7L * 24 * 60 * 60 * 1000
        private const val MAX_FILES = 2048
        private const val MAX_BYTES = 512_000L
        private val NAME = Regex("([0-9]{1,17})-[0-9a-f-]{36}\\.json")
    }
}
