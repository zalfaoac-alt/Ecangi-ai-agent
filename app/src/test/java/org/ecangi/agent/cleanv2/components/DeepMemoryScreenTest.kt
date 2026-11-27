package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.junit.Assert.*
import org.junit.Test

class DeepMemoryScreenTest {
    @Test fun aChangedFactShowsItsEarlierWordings() {
        val f = FactStore.Fact("1", "هاتف جديد", FactStore.Kind.FACT, 0, 2,
            listOf(FactStore.Version("Realme C67", 0), FactStore.Version("Realme C67 بذاكرة 8", 1)))
        assertEquals("هاتف جديد\n   سابقاً: Realme C67 بذاكرة 8 ← Realme C67", factLine(f))
    }

    @Test fun backupStatusSaysWhereMemoryIs() {
        assertTrue(backupStatus(null).contains("داخل الهاتف"))
        assertTrue(backupStatus("content://x").contains("بعد كل رد"))
    }
}
