package org.ecangi.agent.cleanv2

/** Accessed on the main thread; old engine callbacks cannot finish a newer utterance. */
class ReadAloudState {
    private var sequence = 0L
    var activeId: String? = null
        private set
    fun begin(): String = "eagle_read_${++sequence}".also { activeId = it }
    fun finish(id: String): Boolean {
        if (activeId != id) return false
        activeId = null
        return true
    }
    fun stop() { activeId = null }
}
