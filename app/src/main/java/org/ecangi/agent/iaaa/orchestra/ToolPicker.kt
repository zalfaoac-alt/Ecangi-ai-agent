package org.ecangi.agent.iaaa.orchestra

/**
 * Orders the tools that can do one step. First what the step cannot do without: the tool fits the task, and a later
 * step can read its result. Then the owner's order (Dec 11 2026): usable now, free first, quality, speed. Experience
 * only separates tools that are equal so far. Each rule breaks ties left by the one before it.
 */
internal class ToolPicker(private val experience: ToolExperience) {
    /**
     * [confirmed] = its own words cover the action and enough of the need; otherwise it is shown as a possibility to
     * check, never as "the same step". [serves] = its result can reach the step that needs it.
     */
    class Pick(val option: ToolOption, val fit: Double, val confirmed: Boolean, val serves: Boolean,
        val resting: Boolean)

    /** [mustBeRead] = a later step needs this step's result. */
    fun order(need: String, pool: List<ToolOption>, mustBeRead: Boolean): List<Pick> {
        val picks = TaskFit.score(need, pool).mapNotNull { (option, fit) ->
            val confirmed = fit.action && fit.cover >= MIN_FIT && option.readiness != Readiness.LEAD_ONLY
            val hinted = option.readiness == Readiness.LEAD_ONLY || (option.providerRank ?: HINTS) < HINTS
            if (!confirmed && fit.cover < MIN_FIT && !hinted) null
            else Pick(option, fit.cover, confirmed, !mustBeRead || option.readableByModel,
                experience.resting(option.key))
        }
        val close = (picks.filter { it.confirmed }.maxOfOrNull { it.fit } ?: 0.0) * SAME_CLASS
        val order = compareBy<Pick> { !it.confirmed }
            .thenBy { !it.serves }
            .thenBy { it.fit < close }
            .thenBy { it.option.readiness }
            .thenBy { it.resting }
            .thenBy { it.option.cost }
            .thenByDescending { tenth(experience.reliability(it.option.key)) }
            .thenByDescending { tenth(it.fit) }
            .thenBy { experience.of(it.option.key)?.millis?.takeIf { ms -> ms > 0 } ?: Long.MAX_VALUE }
            .thenBy { it.option.key }
        return best(picks.sortedWith(order), close)
    }

    /** The winner, then equally suitable tools of other origins, so one outage does not take the replacement too. */
    private fun best(sorted: List<Pick>, close: Double): List<Pick> {
        val winner = sorted.firstOrNull() ?: return emptyList()
        val suitable = sorted.drop(1).filter { it.confirmed && it.serves && it.fit >= close }
        val elsewhere = suitable.filter { it.option.origin != winner.option.origin }.distinctBy { it.option.origin }
        return (listOf(winner) + elsewhere + suitable + sorted).distinctBy { it.option.key }.take(SHOWN)
    }

    /** Differences too small to mean anything must not decide. */
    private fun tenth(value: Double) = Math.round(value * TENTHS)

    companion object {
        const val MIN_FIT = 0.3
        const val SHOWN = 3
        /** How many of a provider's first results are shown as possibilities although their words do not match. */
        const val HINTS = 3
        private const val SAME_CLASS = 0.75
        private const val TENTHS = 10
    }
}
