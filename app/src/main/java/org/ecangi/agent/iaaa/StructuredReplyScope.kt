package org.ecangi.agent.iaaa

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/** An internal model call requires its exact structured payload and full authorized evidence, not UI decoration. */
internal class StructuredReplyScope : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<StructuredReplyScope> {
        suspend fun active(): Boolean = coroutineContext[Key] != null
    }
}
