package org.ecangi.agent.iaaa.discovery

/**
 * One separate seed for each trial. Kotlin's Random gives related first numbers for neighbouring seeds: with seeds
 * 1, 2, 3 ... the trials were not independent, and the engine's false findings rose to 11.7 % where 5 % is promised
 * (found by DiscoveryBenchTest on 2026-12-26). Every seed is therefore mixed with the finaliser of SplitMix64
 * (Steele, Lea and Flood, OOPSLA 2014; constants as in java.util.SplittableRandom).
 */
object TrialSeeds {
    private const val STEP = -7046029254386353131L
    private const val FIRST = -4658895280553007687L
    private const val SECOND = -7723592293110705685L
    private const val SHIFT_A = 30
    private const val SHIFT_B = 27
    private const val SHIFT_C = 31

    /** [stream] keeps the ideas apart, so that two ideas never share their luck. */
    fun of(seed: Long, stream: Int, trial: Int): Long = mix(mix(mix(seed) + stream) + trial)

    private fun mix(value: Long): Long {
        val a = value + STEP
        val b = (a xor (a ushr SHIFT_A)) * FIRST
        val c = (b xor (b ushr SHIFT_B)) * SECOND
        return c xor (c ushr SHIFT_C)
    }
}
