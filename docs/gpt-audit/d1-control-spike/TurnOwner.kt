package eagle.d1.spike

/** Design spike only. One foreground turn, confined to its UI owner thread.
 * Does not authorize effects, own history, or replace coroutine cancellation.
 * The caller must cancel an unbound job and acknowledge completion if bind fails.
 */
class TurnOwner {
    enum class Phase { IDLE, RESERVED, RUNNING, STOPPING, CLOSED }
    class Token internal constructor()
    var phase: Phase = Phase.IDLE
        private set
    private var active: Token? = null
    private var cancel: (() -> Unit)? = null

    fun reserve(): Token? {
        if (phase != Phase.IDLE) return null
        return Token().also { active = it; phase = Phase.RESERVED }
    }

    fun bind(token: Token, cancel: () -> Unit): Boolean {
        if (active !== token || phase != Phase.RESERVED) return false
        this.cancel = cancel
        phase = Phase.RUNNING
        return true
    }

    fun canPublish(token: Token): Boolean = active === token && phase == Phase.RUNNING

    fun finish(token: Token): Boolean {
        if (active !== token) return false
        active = null
        cancel = null
        phase = Phase.IDLE
        return true
    }

    fun stop() {
        if (phase != Phase.RESERVED && phase != Phase.RUNNING) return
        phase = Phase.STOPPING
        val callback = cancel
        cancel = null
        callback?.invoke()
    }

    fun close() {
        if (phase == Phase.CLOSED) return
        phase = Phase.CLOSED
        active = null
        val callback = cancel
        cancel = null
        callback?.invoke()
    }
}
