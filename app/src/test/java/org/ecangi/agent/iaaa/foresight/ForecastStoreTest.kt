package org.ecangi.agent.iaaa.foresight

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ForecastStoreTest {
    @get:Rule val temp = TemporaryFolder()
    private fun store(name: String = ForecastStore.FILE_NAME) = ForecastStore(File(temp.root, name))
    private fun make(id: String) = Forecast(id, "q $id", "yes", 0.4, 1, 100)

    @Test fun whatWasSaidSurvivesARestartAndACopyAddsOnlyWhatIsMissing() {
        val one = store().add(::make)
        assertEquals(one, store().get(one.id))
        assertEquals(0.7, store().update(one.id) { it.revised(0.7, listOf(0.7), 5) }!!.chance, 0.0)
        assertNull(store().update("unknown") { it })
        val other = store("other.json").apply { add(::make) }
        assertEquals(1, other.mergeFrom(store().all()))
        assertEquals(0, other.mergeFrom(store().all()))
        assertEquals(2, other.all().size)
    }

    @Test fun onlyTheAskedOneIsRemoved() {
        val one = store().add(::make); val two = store().add(::make)
        assertTrue(store().remove(one.id))
        assertFalse(store().remove(one.id))
        assertEquals(listOf(two), store().all())
    }
}
