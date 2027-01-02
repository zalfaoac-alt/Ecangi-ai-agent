package org.ecangi.agent.iaaa.watch

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WatchStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val store by lazy { WatchStore(File(tmp.root, "watches.json")) }

    @Test fun aStoppedOrChangedWatchMakesARunningLookCountForNothing() {
        val begun = store.add("gold", "", 5, 0, now = 10)
        assertEquals("Android allows no faster pace", Watch.SOONEST, begun.everyMinutes)
        assertTrue(store.still(begun))
        store.turn(begun.id, on = false, now = 20)
        assertFalse(store.still(begun))
        val again = checkNotNull(store.turn(begun.id, on = true, now = 30))
        assertFalse("a look from before the stop", store.still(begun))
        assertTrue(store.still(again))
        assertEquals(30L, again.nextAt)
    }

    @Test fun aWatchWhoseTimeWasOverGoesOnWithoutThatEnd() {
        val w = store.add("gold", "", 60, until = 15, now = 10)
        store.update(w.id) { it.copy(nextAt = 20, on = false) }
        assertEquals(0L, store.turn(w.id, on = true, now = 30)?.until)
    }

    @Test fun aRemovedWatchLeavesNothingOfItsWords() {
        val w = store.add("secret subject", "", 60, 0, now = 10)
        store.add("gold", "", 60, 0, now = 10)
        assertTrue(store.remove(w.id))
        assertFalse(store.remove(w.id))
        assertEquals(listOf("gold"), store.all().map { it.subject })
        assertTrue(tmp.root.listFiles().orEmpty().none { "secret subject" in it.readText() })
    }

    @Test fun fromACopyAWatchComesBackAtRestAndNothingHereChanges() {
        val here = store.add("here", "", 60, 0, 1)
        val copy = listOf(here.copy(subject = "other words"), Watch("far", "gold", on = true, nextAt = 5, owed = "x"))
        assertEquals(1, store.mergeFrom(copy))
        assertEquals("here", store.get(here.id)?.subject)
        assertEquals(listOf(false, ""), store.get("far")!!.let { listOf(it.on, it.owed) })
        assertEquals("a second time changes nothing", 0, store.mergeFrom(copy))
    }
}
