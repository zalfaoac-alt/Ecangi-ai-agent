package org.ecangi.agent.iaaa.execution

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * One visible line per agent event, newest last. Fed by the same events that used to
 * reach only the notification shade (task state, approval requests). Bounded to [MAX].
 */
object ActivityFeed {
    const val MAX = 30
    private val mutable = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = mutable.asStateFlow()

    fun post(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        mutable.value = (mutable.value + clean).takeLast(MAX)
    }

}
