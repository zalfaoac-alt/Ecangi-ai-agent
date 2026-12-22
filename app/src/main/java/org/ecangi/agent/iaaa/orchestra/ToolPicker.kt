package org.ecangi.agent.iaaa.orchestra

/**
 * Orders the tools that can do one step. The owner's order (Dec 11 2026): what does the job, then free first, then
 * quality, then speed. Each rule only breaks a tie left by the one before it, so every choice can be explained.
 */
internal class ToolPicker(private val experience: ToolExperience) {
    class Pick(val option: ToolOption, val fit: Double, val resting: Boolean)

    /** [mustBeRead] = a later step needs this step's result, so a tool the model can read goes first. */
    fun order(need: String, pool: List<ToolOption>, mustBeRead: Boolean): List<Pick> {
        val fits = TaskFit.score(need, pool).filterValues { it >= MIN_FIT }
        val close = (fits.values.maxOrNull() ?: 0.0) * SAME_CLASS
        val order = compareBy<Pick> { it.resting }
            .thenBy { mustBeRead && !it.option.readableByModel }
            .thenBy { it.fit < close }
            .thenBy { it.option.readiness }
            .thenBy { it.option.cost }
            .thenByDescending { tenth(experience.reliability(it.option.key)) }
            .thenByDescending { tenth(it.fit) }
            .thenBy { experience.of(it.option.key)?.millis?.takeIf { ms -> ms > 0 } ?: Long.MAX_VALUE }
            .thenBy { it.option.key }
        val sorted = fits.map { (o, f) -> Pick(o, f, experience.resting(o.key)) }.sortedWith(order)
        return best(sorted)
    }

    /** The winner, then replacements from other origins first: one outage must not take the replacement with it. */
    private fun best(sorted: List<Pick>): List<Pick> {
        val winner = sorted.firstOrNull() ?: return emptyList()
        val (same, other) = sorted.drop(1).partition { it.option.origin == winner.option.origin }
        return (listOf(winner) + other.distinctBy { it.option.origin } + same +
            other).distinctBy { it.option.key }.take(SHOWN)
    }

    /** Differences too small to mean anything must not decide. */
    private fun tenth(value: Double) = Math.round(value * TENTHS)

    companion object {
        const val MIN_FIT = 0.3
        const val SHOWN = 3
        private const val SAME_CLASS = 0.75
        private const val TENTHS = 10
    }
}
