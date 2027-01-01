package org.ecangi.agent.iaaa.council

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The Council's hourly cost brake. Usage is kept in a small record that survives a restart.
 * - No record yet: first run.
 * - A record that is empty, blank, unreadable or not numbers cannot be trusted, so it counts as a full window of use.
 * - Usage is never dropped because the clock moved backwards; a time in the future is counted as "now".
 * - The record is replaced atomically, so an interrupted write leaves the previous valid record in place.
 * - If the new record cannot be saved the call is refused and nothing is counted.
 */
internal class CouncilBrake(private val file: File?, private val limit: Int, private val windowMs: Long) {
    private val used = mutableListOf<Long>()
    private var loaded = false

    /** Returns null when a council may run (and counts it), or the refusal code. */
    @Synchronized fun check(): String? {
        load()
        val now = System.currentTimeMillis()
        used.removeAll { now - it > windowMs }
        val refusal = when {
            used.size >= limit -> TOO_MANY
            else -> if (save(used + now)) null else UNAVAILABLE
        }
        if (refusal == null) used += now
        return refusal
    }

    private fun load() {
        if (loaded) return
        loaded = true
        val now = System.currentTimeMillis()
        val record = file?.takeIf { it.exists() } ?: return
        val times = runCatching { parse(record.readText()) }.getOrNull()
        used += times?.map { minOf(it, now) } ?: List(limit) { now }
    }

    private fun parse(text: String): List<Long> {
        val lines = text.lines().filter { it.isNotBlank() }
        require(lines.isNotEmpty()) { "empty record" }
        return lines.map { it.trim().toLong() }
    }

    private fun save(times: List<Long>): Boolean {
        val target = file ?: return true
        val temp = File(target.parentFile, target.name + ".tmp")
        val saved = runCatching {
            FileOutputStream(temp).use { out ->
                out.write(times.joinToString("\n").toByteArray())
                out.fd.sync()
            }
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        }.isSuccess
        if (!saved) runCatching { temp.delete() }
        return saved
    }

    companion object {
        const val TOO_MANY = "TOO_MANY_CALLS"
        const val UNAVAILABLE = "BRAKE_UNAVAILABLE"
    }
}
