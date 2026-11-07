package org.ecangi.agent

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

data class ApprovalPrompt(val tool: String, val arguments: String)

/** A single active request. Explicit UI tap is required; timeout/absence always denies. */
object AgentApprovalCoordinator {
    private val pendingState = MutableStateFlow<ApprovalPrompt?>(null)
    val pending: StateFlow<ApprovalPrompt?> = pendingState
    private var reply: CompletableDeferred<Boolean>? = null

    @Synchronized private fun install(prompt: ApprovalPrompt): CompletableDeferred<Boolean>? {
        if (reply != null) return null
        return CompletableDeferred<Boolean>().also { reply = it; pendingState.value = prompt }
    }

    fun request(tool: String, arguments: String): Boolean {
        val deferred = install(ApprovalPrompt(tool, arguments)) ?: return false
        return try {
            runBlocking { withTimeoutOrNull(120_000L) { deferred.await() } ?: false }
        } finally {
            synchronized(this) {
                if (reply === deferred) { reply = null; pendingState.value = null }
            }
        }
    }

    @Synchronized fun respond(approved: Boolean) {
        reply?.complete(approved)
        reply = null
        pendingState.value = null
    }
}
