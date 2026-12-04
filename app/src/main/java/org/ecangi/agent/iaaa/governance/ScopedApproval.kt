package org.ecangi.agent.iaaa.governance

import java.security.MessageDigest
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull

/** Only locally held, immutable scope data. Provider and task identifiers are not approval tokens. */
internal sealed interface ApprovalScope {
    data class ToolCall(val providerCallId: String, val tool: String, val argumentDigest: String) : ApprovalScope
    data class VoiceDialog(val presentationDigest: String) : ApprovalScope
}

internal fun approvalFingerprint(vararg fields: String): String {
    val hash = MessageDigest.getInstance("SHA-256")
    fields.forEach { field ->
        val bytes = field.toByteArray(Charsets.UTF_8)
        hash.update(ByteBuffer.allocate(Int.SIZE_BYTES).putInt(bytes.size).array())
        hash.update(bytes)
    }
    return hash.digest().joinToString("") { "%02x".format(it) }
}

internal fun approvalElapsedMillis() = TimeUnit.NANOSECONDS.toMillis(System.nanoTime())

internal data class ScopedApproval<Id : Any>(val id: Id, val scope: ApprovalScope, val issuedAt: Long)

/**
 * Single in-memory approval for an immutable presentation. The callback may decide only the exact local ID.
 * No lock is held across a suspension; timeout and cancellation clear only their own pending entry.
 */
internal class ScopedApprovalSlot<Id : Any, Presentation : Any>(
    private val now: () -> Long, private val lifetimeMs: Long
) {
    init { require(lifetimeMs > 0) }
    private class Waiting<Id : Any>(val snapshot: ScopedApproval<Id>) {
        val decision = CompletableDeferred<ScopedApproval<Id>?>()
    }

    private val lock = Any()
    private var current: Waiting<Id>? = null
    private val mutablePending = MutableStateFlow<Presentation?>(null)
    val pending = mutablePending.asStateFlow()

    private fun inTime(issuedAt: Long): Boolean {
        val currentTime = now()
        return currentTime >= issuedAt && currentTime - issuedAt in 0L until lifetimeMs
    }

    suspend fun request(id: Id, scope: ApprovalScope, presentation: Presentation): ScopedApproval<Id>? {
        val waiting = synchronized(lock) {
            if (current != null) return null
            Waiting(ScopedApproval(id, scope, now())).also {
                current = it
                mutablePending.value = presentation
            }
        }

        return try {
            val result = withTimeoutOrNull(lifetimeMs) { waiting.decision.await() }
            synchronized(lock) {
                result?.takeIf { it === waiting.snapshot && current === waiting && inTime(it.issuedAt) }
            }
        } finally {
            synchronized(lock) {
                if (current === waiting) clear()
            }
        }
    }

    fun isFresh(snapshot: ScopedApproval<Id>): Boolean = inTime(snapshot.issuedAt)

    fun decide(id: Id, allowed: Boolean): Boolean = synchronized(lock) {
        val waiting = current ?: return false
        if (waiting.snapshot.id != id) return false
        val granted = allowed && inTime(waiting.snapshot.issuedAt)
        val accepted = waiting.decision.complete(waiting.snapshot.takeIf { granted })
        accepted && (!allowed || granted)
    }

    fun cancel() = synchronized(lock) {
        current?.decision?.complete(null)
        clear()
    }

    private fun clear() {
        current = null
        mutablePending.value = null
    }
}
