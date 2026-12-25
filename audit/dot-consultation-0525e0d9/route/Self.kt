package org.ecangi.agent.iaaa.selfcheck
import kotlin.coroutines.*
object SelfCheckBoundary { object Key:CoroutineContext.Key<Session>; class Session:AbstractCoroutineContextElement(Key) }
