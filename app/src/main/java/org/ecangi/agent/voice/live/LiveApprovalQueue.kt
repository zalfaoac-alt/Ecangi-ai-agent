package org.ecangi.agent.voice.live

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

internal data class LiveSessionState(val active: Boolean = false, val status: String = "",
    val metrics: String = "", val transcript: String = "", val taskSummary: String = "")

/** Only the exact pending local dialog can authorize a request. */
internal class LiveApprovalQueue(private val now: () -> Long = System::currentTimeMillis) {
    data class Request(val id: Long, val title: String, val message: String, val positive: String)
    private val ids = AtomicLong()
    private val mutablePending = MutableStateFlow<Request?>(null)
    val pending = mutablePending.asStateFlow()
    private var current: Pair<Request, CompletableDeferred<Boolean>>? = null
    private var since = 0L

    suspend fun request(title: String, message: String, positive: String): Boolean {
        val request = Request(ids.incrementAndGet(), title, message, positive)
        val deferred = CompletableDeferred<Boolean>()
        synchronized(this) {
            if (current != null) return false
            current = request to deferred
            since = now()
            mutablePending.value = request
        }
        return try { deferred.await() } finally {
            synchronized(this) {
                if (current?.first?.id == request.id) { current = null; mutablePending.value = null }
            }
        }
    }
    @Synchronized fun decide(id: Long, allowed: Boolean): Boolean {
        val entry = current ?: return false
        if (entry.first.id != id) return false
        // Audit F-S02: a "yes" after the saved-approval time limit is refused, and the refusal is reported as not accepted.
        val inTime = now() - since <= org.ecangi.agent.iaaa.execution.ExecutionPolicy.PER_OPERATION_VALID_MS
        if (allowed && !inTime) { entry.second.complete(false); return false }
        return entry.second.complete(allowed)
    }
    @Synchronized fun cancel() { current?.second?.complete(false); current = null; mutablePending.value = null }
}
