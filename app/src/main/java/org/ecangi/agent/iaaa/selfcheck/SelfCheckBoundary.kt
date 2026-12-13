package org.ecangi.agent.iaaa.selfcheck

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** A native-only session purpose; no user, provider, or tool argument can create it. */
internal object SelfCheckBoundary {
    const val PURPOSE = "selfcheck"
    object Key : CoroutineContext.Key<Session>
    class Session : AbstractCoroutineContextElement(Key)
}
