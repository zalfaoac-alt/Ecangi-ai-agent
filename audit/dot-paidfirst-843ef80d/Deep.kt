package org.ecangi.agent.iaaa.cognitive
import kotlin.coroutines.*
class DeepThinking:AbstractCoroutineContextElement(Key){companion object Key:CoroutineContext.Key<DeepThinking>{const val FAST="fast";const val FALLBACK_MODEL="fallback-model"};fun completed(x:String){};fun abandonDeep(){}}
