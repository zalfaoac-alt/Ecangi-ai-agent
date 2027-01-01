package org.ecangi.agent.iaaa.discovery

import kotlin.random.Random

/** One paired try: the same case with and without the change, each scored from 0 to 1. */
data class Trial(val changed: Double, val unchanged: Double) {
    val valid get() = changed in 0.0..1.0 && unchanged in 0.0..1.0
    val gain get() = changed - unchanged
}

/**
 * An experiment is code that was written and reviewed, chosen by name. Text of a model or a web page never becomes an
 * experiment. [seed] fixes everything random, so each trial can be repeated exactly. Null: this trial gave no result.
 */
fun interface Experiment { suspend fun trial(seed: Long): Trial? }

/** A simulation in which both sides meet the same chance events, so that the difference is due to the change. */
class PairedSimulation(private val run: (random: Random, changed: Boolean) -> Double) : Experiment {
    override suspend fun trial(seed: Long): Trial = Trial(run(Random(seed), true), run(Random(seed), false))
}
