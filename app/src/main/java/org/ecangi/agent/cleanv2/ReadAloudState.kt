package org.ecangi.agent.cleanv2

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Accessed on the main thread; old engine callbacks cannot finish a newer utterance. */
class ReadAloudState {
    private var sequence = 0L
    private var dispatchSequence = 0L
    private var pendingPiece: String? = null
    private val audibleState = MutableStateFlow(false)
    val playing = audibleState.asStateFlow()

    fun queuedPiece(turn: String): String {
        clearPlayback()
        return "$turn#${++dispatchSequence}".also { pendingPiece = it }
    }

    fun startedPlaying(id: String): Boolean {
        if (id != pendingPiece) return false
        audibleState.value = true
        return true
    }

    fun clearPlayback() {
        pendingPiece = null
        audibleState.value = false
    }
    var activeId: String? = null
        private set
    fun begin(): String = "eagle_read_${++sequence}".also { clearPlayback(); activeId = it }
    fun finish(id: String): Boolean {
        if (activeId != id) return false
        stop()
        return true
    }
    fun stop() { clearPlayback(); activeId = null }
}
