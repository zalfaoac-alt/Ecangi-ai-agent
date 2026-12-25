package org.ecangi.agent.iaaa.composio
import kotlin.coroutines.*
class PromiseGmailRun(val requireActive:()->Unit):AbstractCoroutineContextElement(Key){companion object Key:CoroutineContext.Key<PromiseGmailRun>}
