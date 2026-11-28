package org.ecangi.agent.cleanv2

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Main-thread state machine. Every callback must carry the identifier it received when work was started. */
internal class VoiceTurnState {
    enum class Phase { STARTING, LISTENING, USER_SPEAKING, TRANSCRIBING, ENDPOINTING, THINKING, BUFFERING,
        SPEAKING, INTERRUPTED, MUTED, ERROR, STOPPING }

    data class Turn(val session: Long, val sequence: Long)
    sealed interface State {
        data object Idle : State
        data class Active(val turn: Turn, val phase: Phase, val problem: String? = null) : State
    }

    private var sequence = 0L
    private val mutable = MutableStateFlow<State>(State.Idle)
    val state = mutable.asStateFlow()
    val active get() = state.value as? State.Active

    fun start(): Turn? {
        if (active != null) return null
        return Turn(++sequence, 1).also { mutable.value = State.Active(it, Phase.STARTING) }
    }

    fun move(turn: Turn, phase: Phase, problem: String? = null): Boolean {
        val from = active ?: return false
        if (from.turn != turn || phase !in transitions.getValue(from.phase)) return false
        mutable.value = State.Active(turn, phase, problem)
        return true
    }

    fun next(turn: Turn): Turn? {
        val from = active ?: return null
        if (from.turn != turn || from.phase !in setOf(Phase.SPEAKING, Phase.INTERRUPTED, Phase.MUTED, Phase.ERROR)) return null
        return turn.copy(sequence = turn.sequence + 1).also { mutable.value = State.Active(it, Phase.STARTING) }
    }

    fun stop(): Turn? {
        val from = active ?: return null
        if (from.phase == Phase.STOPPING) return null
        mutable.value = State.Active(from.turn, Phase.STOPPING)
        return from.turn
    }

    fun stopped(turn: Turn) {
        if (active == State.Active(turn, Phase.STOPPING)) mutable.value = State.Idle
    }

    companion object {
        private val transitions = mapOf(
            Phase.STARTING to setOf(Phase.LISTENING, Phase.USER_SPEAKING, Phase.TRANSCRIBING, Phase.ENDPOINTING, Phase.ERROR, Phase.MUTED),
            Phase.LISTENING to setOf(Phase.USER_SPEAKING, Phase.ENDPOINTING, Phase.MUTED, Phase.ERROR),
            Phase.USER_SPEAKING to setOf(Phase.LISTENING, Phase.TRANSCRIBING, Phase.ENDPOINTING, Phase.MUTED, Phase.ERROR),
            Phase.TRANSCRIBING to setOf(Phase.LISTENING, Phase.ENDPOINTING, Phase.USER_SPEAKING, Phase.MUTED, Phase.ERROR),
            Phase.ENDPOINTING to setOf(Phase.LISTENING, Phase.USER_SPEAKING, Phase.THINKING, Phase.MUTED, Phase.ERROR),
            Phase.THINKING to setOf(Phase.BUFFERING, Phase.ERROR),
            Phase.BUFFERING to setOf(Phase.SPEAKING, Phase.ERROR),
            Phase.SPEAKING to setOf(Phase.INTERRUPTED, Phase.ERROR),
            Phase.INTERRUPTED to setOf(Phase.ERROR),
            Phase.MUTED to setOf(Phase.ERROR),
            Phase.ERROR to emptySet(),
            Phase.STOPPING to emptySet()
        )
    }
}
