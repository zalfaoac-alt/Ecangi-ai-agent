package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.speaking
import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepMemoryScreenTest {
    @Test fun aChangedFactShowsItsEarlierWordings() {
        val f = FactStore.Fact("1", "هاتف جديد", FactStore.Kind.FACT, 0, 2,
            listOf(FactStore.Version("Realme C67", 0), FactStore.Version("Realme C67 بذاكرة 8", 1)))
        assertEquals("هاتف جديد\n   سابقاً: Realme C67 بذاكرة 8 ← Realme C67", speaking("ar") { factLine(f) })
    }

    @Test fun backupStatusSaysWhereMemoryIs() {
        assertTrue(speaking("ar") { backupStatus(null) }.contains("داخل الهاتف"))
        assertTrue(speaking("ar") { backupStatus("content://x") }.contains("بعد كل رد"))
    }
}
