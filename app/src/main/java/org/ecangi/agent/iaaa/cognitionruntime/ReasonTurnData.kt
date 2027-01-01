package org.ecangi.agent.iaaa.cognitionruntime

import org.ecangi.agent.iaaa.metacog.ReasonContext

/** The foreground entry owns this snapshot; it cannot be supplied as an argument by a model. */
internal class ReasonTurnData(val context: ReasonContext) :
    kotlin.coroutines.AbstractCoroutineContextElement(Key) {
    companion object Key : kotlin.coroutines.CoroutineContext.Key<ReasonTurnData>
}
