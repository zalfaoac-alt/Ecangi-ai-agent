package org.ecangi.agent.cleanv2.live

/** The model's tool arguments are never forwarded for execution; the owner must review and send. */
internal class EagleLiveBridge {
    data class Draft(val turn: Long, val capturedAt: Long, val ownerWords: String)
    private val owner = StringBuilder()
    private var turn = 0L
    private var capturedAt = 0L
    private var requested = false
    private var interrupted = false

    fun receive(update: LiveVoiceWire.Update, now: Long): Draft? {
        if (update.interrupted || update.cancelled || update.unknownTool) {
            interrupted = true
            owner.clear()
        }
        if (!interrupted) {
            update.ownerWords?.takeUnless(String::isBlank)?.let {
                if (owner.isEmpty()) capturedAt = now
                owner.append(it)
            }
            requested = requested || update.askedEagle
        }
        if (!update.turnComplete) return null
        val draft = if (requested && !interrupted && owner.isNotBlank()) Draft(turn, capturedAt, owner.toString()) else null
        clearTurn()
        return draft
    }

    fun clearTurn() {
        turn++
        owner.clear()
        requested = false
        interrupted = false
    }
}
