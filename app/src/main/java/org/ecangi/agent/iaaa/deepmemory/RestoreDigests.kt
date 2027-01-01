package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.SourceLedger
import org.ecangi.agent.iaaa.schedule.ScheduleStore
import org.ecangi.agent.iaaa.projects.ProjectStore
import org.ecangi.agent.iaaa.selfimprove.FailureLog
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest

/** Versioned digests for the sealed restore baseline; no memory text is written to the baseline. */
internal class RestoreDigests private constructor(private val legacy: Boolean) {
    class AmbiguousLegacy : IllegalArgumentException("Legacy restore digest cannot bind ambiguous fields")

    fun hash(vararg parts: Any?): String {
        val digest = MessageDigest.getInstance("SHA-256")
        if (legacy) {
            // Older, already sealed baselines stay usable for unequivocal fields; never certify ambiguous records.
            if (parts.any { it == null || parts.size > 1 && SEPARATOR in it.toString() }) throw AmbiguousLegacy()
            digest.update(parts.joinToString(SEPARATOR.toString()).toByteArray(Charsets.UTF_8))
        } else {
            parts.forEach { part ->
                val tag = when (part) {
                    null -> NULL_TAG
                    is String -> STRING_TAG
                    is Number -> NUMBER_TAG
                    is Boolean -> BOOLEAN_TAG
                    is Enum<*> -> ENUM_TAG
                    else -> OTHER_TAG
                }
                val text = if (part is Enum<*>) part.name else part?.toString().orEmpty()
                val bytes = Charsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(text))
                digest.update(tag)
                digest.update(ByteBuffer.allocate(Int.SIZE_BYTES).putInt(bytes.remaining()).array())
                digest.update(bytes)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun usageHash(calls: Long, input: Long, cached: Long, output: Long, partial: Boolean): String =
        if (partial) hash(calls, input, cached, output, "partial") else hash(calls, input, cached, output)

    fun projectContent(p: ProjectStore.Project) = hash(p.name, p.objective, p.state, p.stage, p.status, p.updated)
    /** Each field with its own digest: merging may select different sides but never a third value. */
    fun projectFields(p: ProjectStore.Project) = listOf(hash(p.name), hash(p.objective), hash(p.state), hash(p.stage), hash(p.status))
    fun projectDates(p: ProjectStore.Project) = listOf(p.stateAt, p.stageAt, p.statusAt)
    fun entryContent(e: ProjectStore.Entry) = hash(e.kind, e.text, e.at, e.due, e.state)
    fun noteContent(e: SovereignMemory.Entry) = hash(e.key, e.value, e.timestamp)
    /** A local reference must retain its id and source metadata, even when the incoming backup lacks metadata. */
    fun sourceDetail(e: SourceLedger.Entry): String =
        hash(e.sourceId, *e.meta.toSortedMap().flatMap { (key, value) -> listOf(key, value) }.toTypedArray())

    fun scheduleContent(entry: ScheduleStore.Entry): String =
        hash(ScheduleStore.encode(entry).put("awaitingActivation", entry.awaitingActivation).toString())

    fun eventKey(e: FailureLog.Event) = hash(e.time, e.kind, e.key, e.example)

    companion object {
        const val VERSION_FIELD = "restore_digest_version"
        const val CURRENT = 2
        private const val SEPARATOR = '\u0001'
        private const val NULL_TAG: Byte = 0
        private const val STRING_TAG: Byte = 1
        private const val NUMBER_TAG: Byte = 2
        private const val BOOLEAN_TAG: Byte = 3
        private const val ENUM_TAG: Byte = 4
        private const val OTHER_TAG: Byte = 5

        fun current() = RestoreDigests(false)

        fun forBaseline(o: JSONObject): RestoreDigests {
            if (!o.has(VERSION_FIELD)) return RestoreDigests(true)
            val value = o.opt(VERSION_FIELD)
            require(value == CURRENT || value == CURRENT.toLong()) { "Unknown restore digest version" }
            return current()
        }
    }
}
