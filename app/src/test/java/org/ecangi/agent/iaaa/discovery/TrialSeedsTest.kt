package org.ecangi.agent.iaaa.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.SplittableRandom
import kotlin.random.Random

class TrialSeedsTest {
    @Test fun `mixes like the Java library`() {
        listOf(0L, 1L, -5L, 1L shl 40).forEach { s ->
            val outer = SplittableRandom(SplittableRandom(s).nextLong() + 3).nextLong()
            assertEquals(SplittableRandom(outer + 9).nextLong(), TrialSeeds.of(s, 3, 9))
        }
    }

    /** Averages over blocks of neighbouring trials must scatter as independent numbers do. */
    @Test fun `neighbouring trials are independent`() {
        fun second(block: Int, trial: Int) =
            Random(TrialSeeds.of(block.toLong(), 0, trial)).let { r -> r.nextDouble(); r.nextDouble() }
        val averages = List(1_000) { block -> List(200) { second(block, it) }.average() }
        val mean = averages.average()
        val scatter = averages.sumOf { (it - mean) * (it - mean) } / averages.size * 12 * 200
        assertTrue("$scatter", scatter in 0.85..1.15)
    }
}
