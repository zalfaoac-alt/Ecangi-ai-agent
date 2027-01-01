package org.ecangi.agent.iaaa.deepmemory

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** An open facts store never outlives its device key: reads and writes both stop when the key is withdrawn. */
class FactKeyWithdrawalTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun writesAndReadsStopTheMomentTheKeyIsWithdrawnAndResumeWhenItReturns() {
        var key = true
        val table = MapTable()
        val backend = RowFactBackend(table, { emptyList() }) { key }
        val store = FactStore(File(tmp.root, "facts.json"), backend)
        store.add("lives in Beirut", FactStore.Kind.PROFILE, status = FactStore.Status.CONFIRMED)
        val written = table.writes
        key = false
        assertNull("a write without the key must not be reported as stored",
            store.add("likes tea", FactStore.Kind.FACT))
        assertEquals(written, table.writes)
        assertTrue(!backend.healthy())
        key = true
        assertTrue(backend.healthy())
        assertEquals(1L, backend.count())
    }
}
