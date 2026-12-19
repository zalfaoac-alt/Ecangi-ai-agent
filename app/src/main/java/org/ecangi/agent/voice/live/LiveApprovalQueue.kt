package org.ecangi.agent.voice.live

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

internal data class LiveSessionState(val active: Boolean = false, val status: String = "",
    val metrics: String = "", val transcript: String = "")

/** Only the exact pending local dialog can authorize a request. */
internal class LiveApprovalQueue {
    data class Request(val id: Long, val title: String, val message: String, val positive: String)
    private val ids = AtomicLong()
    private val mutablePending = MutableStateFlow<Request?>(null)
    val pending = mutablePending.asStateFlow()
    private var current: Pair<Request, CompletableDeferred<Boolean>>? = null

    suspend fun request(title: String, message: String, positive: String): Boolean {
        val request = Request(ids.incrementAndGet(), title, message, positive)
        val deferred = CompletableDeferred<Boolean>()
        synchronized(this) {
            if (current != null) return false
            current = request to deferred
            mutablePending.value = request
        }
        return try { withTimeoutOrNull(60_000) { deferred.await() } ?: false } finally {
            synchronized(this) {
                if (current?.first?.id == request.id) { current = null; mutablePending.value = null }
            }
        }
    }
    @Synchronized fun decide(id: Long, allowed: Boolean): Boolean {
        val entry = current ?: return false
        return entry.first.id == id && entry.second.complete(allowed)
    }
    @Synchronized fun cancel() { current?.second?.complete(false); current = null; mutablePending.value = null }
}
