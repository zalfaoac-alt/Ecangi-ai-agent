package org.ecangi.agent.iaaa.screen

/**
 * Ties one screen operation to the moment it was admitted. Any owner Stop or any switch-off of screen control since
 * then ends it for good, so switching back on allows new work but never revives an old tap, typing or reading.
 * It also carries his yes: to work in one money app during [run], and to one element, for this operation alone.
 */
internal class ScreenPermit private constructor(private val stops: Long, private val switchOffs: Long,
    private val run: ScreenRun?) {
    @Volatile private var approved: ScreenElement? = null

    fun valid(): Boolean = !ScreenPolicy.stopped.get() && !ScreenPolicy.moduleOff.get() &&
        stops == ScreenPolicy.stops && switchOffs == offs.get()

    fun enter(app: String) { run?.enter(app) }

    /** An app that moves money, by its name or because he was asked about it. */
    fun money(app: String): Boolean = ScreenPolicy.isBlockedPackage(app) || run?.entered(app) == true

    /** False for password and login-code apps always, and for a money app until he let Eagle in. */
    fun mayWorkIn(app: String): Boolean = !ScreenPolicy.isSecretApp(app) &&
        (!ScreenPolicy.isBlockedPackage(app) || run?.entered(app) == true)

    fun approve(element: ScreenElement) { approved = element }

    /** Must he be asked about this element in this app? Inside a money app every press and every text is asked. */
    fun asksFirst(element: ScreenElement, app: String): Boolean = ScreenPolicy.isSensitive(element.text) || money(app)

    /** Checked again at the moment of dispatch. */
    fun mayTouch(element: ScreenElement, app: String): Boolean = !ScreenPolicy.isBanned(element.text) &&
        mayWorkIn(app) && (approved === element || !asksFirst(element, app))

    companion object {
        /** How many times screen control was switched off; switching it on never lowers it. */
        private val offs = java.util.concurrent.atomic.AtomicLong()

        /** Taken before the first check of an operation, so nothing can slip between admission and dispatch. */
        fun take(run: ScreenRun? = null) = ScreenPermit(ScreenPolicy.stops, offs.get(), run)

        /** Counted before the flag is raised: an operation admitted earlier is ended even by a quick off and on. */
        fun switchOff() { offs.incrementAndGet(); ScreenPolicy.moduleOff.set(true) }
    }
}
