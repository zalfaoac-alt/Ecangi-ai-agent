package org.ecangi.agent.iaaa.waiting

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WaitingActionsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val store by lazy { WaitingActions(File(tmp.root, "w.json")) }

    @Test fun theSameActWaitsOnceAndIsTakenOnce() {
        store.add("dial", JSONObject("""{"number":"1"}"""), "اتصل", listOf("web_search"), 1)
        val item = store.add("dial", JSONObject("""{"number":"1"}"""), "اتصل اليوم", emptyList(), 2)!!
        assertEquals(listOf(item), store.all())
        assertEquals(item, store.take(item.id)); assertNull("never twice", store.take(item.id))
        assertTrue(store.putBack(item)); assertTrue(store.putBack(item)); assertEquals(1, store.all().size)
    }

    @Test fun aDamagedListIsNotAnEmptyOne() {
        File(tmp.root, "w.json").writeText("{broken")
        assertThrows(Exception::class.java) { store.all() }
    }
}
