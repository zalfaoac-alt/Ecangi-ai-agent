package org.ecangi.agent.iaaa.modules

import kotlinx.coroutines.CancellationException
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/**
 * Carries a module's permit through a whole background turn. Android cancels such work a moment after the owner's
 * switch; until then this is asked right before every request to a model, retries included, so none leaves meanwhile.
 */
internal class WorkLease(private val holds: () -> Boolean) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<WorkLease> {
        /** A narrower attempt may add a condition without discarding the enclosing module's permit. */
        suspend fun joined(holds: () -> Boolean): WorkLease {
            val outer = coroutineContext[Key]
            return WorkLease { outer?.holds?.invoke() != false && holds() }
        }

        /** Does nothing for work without a lease, such as his own chat. */
        suspend fun require() {
            if (coroutineContext[Key]?.holds?.invoke() == false)
                throw CancellationException("The owner switched this work off")
        }
    }
}
