package org.ecangi.agent.iaaa.deepmemory

import java.util.concurrent.ConcurrentHashMap

/** What could not be saved in memory since the last success, so the owner sees it instead of losing it silently. */
internal object MemoryWriteHealth {
    enum class Kind { FACTS, SUMMARY, LEARNING }

    private val failed = ConcurrentHashMap<Kind, Long>()

    fun saved(kind: Kind) { failed.remove(kind) }
    fun failed(kind: Kind, now: Long = System.currentTimeMillis()) { failed.putIfAbsent(kind, now) }
    fun problems(): Map<Kind, Long> = failed.toMap()

    /** Runs one save; a failure is recorded and never thrown into the reply. Cancellation passes through. */
    suspend fun <T> track(kind: Kind, block: suspend () -> T): T? = try {
        block().also { saved(kind) }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        failed(kind)
        null
    }
}
