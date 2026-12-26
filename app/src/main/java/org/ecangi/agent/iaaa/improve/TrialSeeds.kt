package org.ecangi.agent.iaaa.improve

/**
 * Pair arms share one seed per task. Bind it to trusted fingerprint rather than task label or order.
 * SplitMix64 finalizer from P17 TrialSeeds (Steele, Lea and Flood, OOPSLA 2014).
 */
internal object TrialSeeds {
    private const val STEP = -7046029254386353131L
    private const val FIRST = -4658895280553007687L
    private const val SECOND = -7723592293110705685L
    private const val SHIFT_A = 30
    private const val SHIFT_B = 27
    private const val SHIFT_C = 31
    private const val KEY_HEX_LENGTH = 16
    private const val HEX_RADIX = 16

    fun forTask(seed: Long, fingerprint: String): Long {
        val key = ImprovementHistory.digest("P16-EVALUATOR-TASK-V1", fingerprint)
            .take(KEY_HEX_LENGTH).toULong(HEX_RADIX).toLong()
        return mix(mix(seed) xor key)
    }

    private fun mix(value: Long): Long {
        val a = value + STEP
        val b = (a xor (a ushr SHIFT_A)) * FIRST
        val c = (b xor (b ushr SHIFT_B)) * SECOND
        return c xor (c ushr SHIFT_C)
    }
}
