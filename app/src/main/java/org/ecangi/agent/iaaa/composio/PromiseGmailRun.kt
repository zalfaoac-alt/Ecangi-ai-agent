package org.ecangi.agent.iaaa.composio

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Owned, read-only scan state. Never created from model arguments or shared across scans. */
internal class PromiseGmailRun(
    val requireActive: () -> Unit
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<PromiseGmailRun> {
        fun validCursor(value: Any?): String? = (value as? String)?.takeIf { token ->
            token.length in 1..1024 && token.all { it.code in 33..126 }
        }
    }

    @Volatile var account: String? = null
        private set

    @Synchronized fun bind(approved: String) {
        requireActive()
        check(account == null || account == approved) { "GMAIL_ACCOUNT_CHANGED" }
        account = approved
    }

    fun isReadAllowed(review: ComposioClient.Reviewed): Boolean = review.toolkit == "gmail" &&
        review.tier == ComposioGate.Tier.READ_ONLY && !review.showsChargeWarning &&
        review.slug in setOf(GmailReadSummary.SLUG, GmailReadSummary.THREAD_SLUG)
}

/** A scoped synchronous guard; ordinary connector operations on another thread are unaffected. */
internal class ComposioDispatchFence {
    private val guard = ThreadLocal<() -> Unit>()
    fun check() { guard.get()?.invoke() }
    fun <T> run(active: (() -> Unit)?, block: () -> T): T {
        if (active == null) return block()
        val previous = guard.get()
        guard.set(active)
        return try { block() } finally {
            if (previous == null) guard.remove() else guard.set(previous)
        }
    }
}

internal fun <T> ComposioClient.withDispatchFence(active: (() -> Unit)?, block: () -> T): T =
    dispatchFence.run(active, block)
