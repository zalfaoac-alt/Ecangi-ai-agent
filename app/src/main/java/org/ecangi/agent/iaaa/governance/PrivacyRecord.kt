package org.ecangi.agent.iaaa.governance

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** PRC-19: how many values were hidden since Eagle was opened. Numbers only: the values themselves are never kept. */
internal object PrivacyRecord {
    data class State(val requests: Int = 0, val last: Map<PrivateValues.Kind, Int> = emptyMap(),
                     val hidden: Map<PrivateValues.Kind, Int> = emptyMap(),
                     val clues: Set<Reidentification.Clue> = emptySet())

    private val now = MutableStateFlow(State())
    val state: StateFlow<State> = now

    fun sent(counts: Map<PrivateValues.Kind, Int>, clues: Set<Reidentification.Clue> = emptySet()) = now.update { old ->
        // Each request carries the conversation again, so the most in one request is told, not a growing sum.
        State(old.requests + 1, counts.toMap(), (old.hidden.keys + counts.keys)
            .associateWith { maxOf(old.hidden[it] ?: 0, counts[it] ?: 0) }, clues)
    }
}
