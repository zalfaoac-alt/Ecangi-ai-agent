package org.ecangi.agent.iaaa.perf

/** Counts in memory between two writes. Called from the screen's thread, the frame listener and the watcher. */
internal class PaceTally {
    private var now = PaceDay()

    @Synchronized private fun add(more: PaceDay) { now += more }

    fun started(start: StartupClock.Start) =
        add(if (start.cold) PaceDay(cold = listOf(start.ms)) else PaceDay(warm = listOf(start.ms)))

    @Synchronized fun frame(ms: Long) {
        val frozen = ms >= FreezeWatch.FREEZE_MS
        now = now.copy(frames = now.frames + 1, frozen = now.frozen + if (frozen) 1 else 0,
            slow = now.slow + if (!frozen && ms >= PaceRules.SLOW_FRAME_MS) 1 else 0)
    }

    /** [waitedMs] = from his finger on the glass until Eagle took the touch. */
    @Synchronized fun touched(waitedMs: Long) {
        val waited = waitedMs.coerceAtLeast(0)
        now = now.copy(touches = now.touches + 1, worstTouch = maxOf(now.worstTouch, waited),
            late = now.late + if (waited > PaceRules.LATE_TOUCH_MS) 1 else 0)
    }

    fun froze(freeze: Freeze) = add(PaceDay(freezes = 1, worst = freeze))
    fun shortage() = add(PaceDay(lowMemory = 1))

    /** Everything counted so far; counting starts again. */
    @Synchronized fun take(): PaceDay = now.also { now = PaceDay() }

    /** Gives back what could not be written. */
    fun back(more: PaceDay) = add(more)
}
