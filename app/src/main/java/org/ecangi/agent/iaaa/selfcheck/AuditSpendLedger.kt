package org.ecangi.agent.iaaa.selfcheck

import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import java.util.UUID
import org.json.JSONException
import org.json.JSONObject

/** Audit-only aggregate in USD micros, separate from owner budgets and ordinary usage. */
internal class AuditSpendLedger(private val file: File) {
    data class Snapshot(val byProvider: Map<String, Long>, val heldMicros: Long, val unknownCost: Boolean) {
        val spent: Long get() = byProvider.values.fold(0L, Math::addExact)
    }

    class Ticket internal constructor(internal val id: UUID)
    private data class State(val spend: MutableMap<String, Long> = mutableMapOf(),
                             val holds: MutableMap<UUID, Map<String, Long>> = mutableMapOf(), var unknown: Boolean = false) {
        fun snapshot() = Snapshot(spend.toMap(), holds.values.flatMap { it.values }.fold(0L, Math::addExact), unknown)
    }

    fun snapshot(): Snapshot = locked { it.snapshot() }

    /** A reservation is written before any call. On crash the reservation is retained, never refunded automatically. */
    fun reserve(upperBounds: Map<String, Long>): Ticket? = locked { state ->
        require(validBounds(upperBounds))
        if (state.unknown || !fits(state.snapshot(), upperBounds)) return@locked null
        val ticket = Ticket(UUID.randomUUID())
        state.holds[ticket.id] = upperBounds.toMap()
        save(state)
        ticket
    }

    fun flagUnknown(ticket: Ticket) = locked { state ->
        if (ticket.id in state.holds && !state.unknown) {
            state.unknown = true
            save(state)
        }
    }

    /** Settle exact provider usage once. Missing or unexpected charges stop further live work. */
    fun settle(ticket: Ticket, actual: Map<String, Long?>, unsettled: Set<String> = emptySet()): Boolean = locked { state ->
        val held = state.holds[ticket.id] ?: return@locked false
        require(actual.keys.all(PROVIDERS::contains) && actual.values.filterNotNull().all { it >= 0 })
        for ((provider, amount) in actual) {
            if (amount != null) state.spend[provider] = Math.addExact(state.spend[provider] ?: 0, amount)
            if (amount == null || provider !in held || (held[provider] ?: 0L) < amount) state.unknown = true
        }
        if (!actual.keys.containsAll(held.keys) || unsettled.isNotEmpty()) state.unknown = true
        state.holds.remove(ticket.id)
        save(state)
        true
    }

    private fun <T> locked(block: (State) -> T): T = synchronized(writeLock) {
        val directory = file.absoluteFile.parentFile
        Files.createDirectories(directory.toPath())
        FileChannel.open(directory.resolve(file.name + ".lock").toPath(), CREATE, WRITE).use { channel ->
            channel.lock().use { block(read()) }
        }
    }

    private fun read(): State {
        if (!file.exists()) return State()
        if (!file.isFile || file.length() !in 2..1_000_000) throw IOException("Audit spend ledger unavailable")
        return try {
            val row = JSONObject(file.readText())
            require(row.opt("version") == VERSION)
            val spend = values(row.getJSONObject("spend"))
            val pending = row.getJSONObject("holds")
            val holds = pending.keys().asSequence().associate { UUID.fromString(it) to
                values(pending.getJSONObject(it)).also { bounds -> require(validBounds(bounds)) } }
            State(spend.toMutableMap(), holds.toMutableMap(), row.opt("unknown") as? Boolean ?: error("Unknown cost flag missing"))
                .also { it.snapshot().spent }
        } catch (_: JSONException) { throw IOException("Audit spend ledger corrupt") }
          catch (_: IllegalArgumentException) { throw IOException("Audit spend ledger corrupt") }
          catch (_: IllegalStateException) { throw IOException("Audit spend ledger corrupt") }
          catch (_: ArithmeticException) { throw IOException("Audit spend ledger corrupt") }
    }

    private fun values(row: JSONObject): Map<String, Long> = row.keys().asSequence().associate {
        val value = row.get(it)
        require(it in PROVIDERS && (value is Int || value is Long))
        it to (value as Number).toLong().also { number -> require(number >= 0) }
    }

    private fun save(state: State) {
        val held = JSONObject().apply { state.holds.forEach { (id, amounts) -> put(id.toString(), JSONObject(amounts)) } }
        val row = JSONObject().put("version", VERSION).put("spend", JSONObject(state.spend))
            .put("holds", held).put("unknown", state.unknown)
        val part = Files.createTempFile(file.absoluteFile.parentFile.toPath(), ".audit-spend-", ".tmp")
        try {
            Files.write(part, row.toString().toByteArray())
            FileChannel.open(part, WRITE).use { it.force(true) }
            Files.move(part, file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally { Files.deleteIfExists(part) }
    }

    companion object {
        private val writeLock = Any()
        private const val VERSION = 1
        const val CEILING_MICROS = 20_000_000L
        private val PROVIDERS = setOf("deepseek", "composio", "gemini", "exa", "tavily", "groq", "openai", "anthropic", "pdfco")

        internal fun knownProvider(provider: String): Boolean = provider in PROVIDERS

        internal fun validBounds(bounds: Map<String, Long>) =
            bounds.isNotEmpty() && bounds.all { (provider, value) -> provider in PROVIDERS && value >= 0 }

        internal fun fits(snapshot: Snapshot, bounds: Map<String, Long>): Boolean {
            val spent = snapshot.spent
            if (spent > CEILING_MICROS || snapshot.heldMicros !in 0..(CEILING_MICROS - spent)) return false
            var free = CEILING_MICROS - spent - snapshot.heldMicros
            for (value in bounds.values) {
                if (value !in 0..free) return false
                free -= value
            }
            return true
        }
    }
}
