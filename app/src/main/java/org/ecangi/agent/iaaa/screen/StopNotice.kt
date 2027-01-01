package org.ecangi.agent.iaaa.screen

/** The sentences about Stop that are true right now, so none outlives what it says (audit AL-01-R1). */
internal enum class StopNotice {
    STOPPED,
    /** Stop itself could not be saved: it would not survive a restart. */
    NOT_SAVED,
    /** One save that was allowed before he stopped is still in the hands of storage. Shown until it has ended. */
    FINISHING;

    companion object {
        /** Pure. While something is finishing, a plain "stopped" is not said. */
        fun of(stopped: Boolean, saved: Boolean, finishing: Boolean): List<StopNotice> =
            if (!stopped) emptyList()
            else listOfNotNull(if (!saved) NOT_SAVED else STOPPED.takeIf { !finishing }, FINISHING.takeIf { finishing })
    }
}
