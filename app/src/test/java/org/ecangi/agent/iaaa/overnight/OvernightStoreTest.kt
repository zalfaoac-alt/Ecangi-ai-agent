package org.ecangi.agent.iaaa.overnight

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class OvernightStoreTest {
    @get:Rule val temp = TemporaryFolder()

    private fun file() = File(temp.root, "overnight_plan.json")
    private fun store() = OvernightStore(file())

    @Test fun aQueuedTaskIsKeptOnceInOrderAndSurvivesARestart() {
        store().enqueue("a")
        store().enqueue("b")
        store().enqueue("a")
        assertEquals(listOf("b", "a"), store().snapshot().queue)
    }

    @Test fun removingReportsWhetherTheTaskWasWaiting() {
        store().enqueue("a")
        assertTrue(store().remove("a"))
        assertFalse(store().remove("a"))
        assertTrue(store().snapshot().queue.isEmpty())
    }

    @Test fun aNightIsCountedClosedAndKeptForTheBrief() {
        store().enqueue("a")
        store().enqueue("b")
        store().beginNight(1_000L, 50L)
        store().setLease("w1")
        store().countStep()
        store().countStep()
        assertEquals(OvernightStore.Night(1_000L, 2, 50L), store().snapshot().night)
        val last = OvernightStore.Last(listOf("a", "b"), OvernightRunner.ALL_DONE, 1_000L, 9_000L, 2, null)
        store().finish(last, listOf("b"))
        val after = store().snapshot()
        assertNull(after.night)
        assertEquals(last, after.last)
        assertEquals(listOf("b"), after.queue)
        assertEquals("the lease of a cut-short step outlives the night", "w1", after.lease)
    }

    @Test fun aDamagedPlanIsSetAsideNotOverwrittenOrTrusted() {
        file().writeText("not json")
        assertEquals(OvernightStore.Snapshot(), store().snapshot())
        assertFalse(file().exists())
        assertTrue(temp.root.listFiles().orEmpty().any { it.name.startsWith("overnight_plan.json.damaged-") })
    }

    @Test fun thePlanHoldsIdsAndCodesOnly() {
        store().enqueue("task-1")
        store().beginNight(5L, null)
        val text = file().readText()
        assertTrue(text.contains("task-1"))
        assertFalse(text.contains("instruction"))
        assertNull(store().snapshot().night?.spendAtStart)
    }

    @Test fun theNightRemembersWhichProviderItsCostBelongsTo() {
        val file = java.io.File.createTempFile("night", ".json").apply { delete() }
        OvernightStore(file).beginNight(1, 5, "backup:a/m#1")
        assertEquals("backup:a/m#1", OvernightStore(file).snapshot().night?.provider)
    }
}
