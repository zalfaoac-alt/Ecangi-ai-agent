package org.ecangi.agent.iaaa.improve

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class TrialSeedsTest {
    @Test fun sameContentSameSeedDifferentContentDifferentSeed() {
        val task = SandboxTask("original", "logic", 2, 2, 5, 90)
        val renamed = task.copy(id = "relabeled", category = "other")
        val seed = TrialSeeds.forTask(42L, task.fingerprint())
        assertEquals(seed, TrialSeeds.forTask(42L, renamed.fingerprint()))
        assertNotEquals(seed, TrialSeeds.forTask(43L, task.fingerprint()))
        assertNotEquals(seed, TrialSeeds.forTask(42L, task.copy(requiredPaths = 3).fingerprint()))
    }

    @Test fun neighbouringFingerprintsHaveDistinctMixedSeeds() {
        val seeds = (0 until 2000).map { TrialSeeds.forTask(1L, "case:$it") }
        assertEquals(2000, seeds.distinct().size)
        assertEquals(seeds, (0 until 2000).map { TrialSeeds.forTask(1L, "case:$it") })
    }
}
