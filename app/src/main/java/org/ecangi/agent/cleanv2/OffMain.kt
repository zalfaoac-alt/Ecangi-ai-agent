package org.ecangi.agent.cleanv2

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * Runs [block] away from the main thread, then always returns to the main thread before handing back
 * its result. Screen state is written right after these calls; this keeps every such write (and the
 * recomposition it starts) on the main thread whatever dispatcher the calling coroutine uses. Compose's
 * UI tests run screen coroutines on an unconfined dispatcher, where a plain withContext(IO) resumes the
 * caller on the background thread and screen state was being changed while the main thread measured it.
 */
suspend fun <T> offMain(context: CoroutineContext = Dispatchers.IO, block: suspend CoroutineScope.() -> T): T {
    val outcome = try { Result.success(withContext(context, block)) } catch (e: Throwable) { Result.failure(e) }
    // Failures and cancellation come back to the main thread too: callers write screen state in their catch blocks.
    return withContext(NonCancellable + Dispatchers.Main.immediate) { outcome.getOrThrow() }
}
