package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.junit.Assert.*
import org.junit.Test

class DeepMemoryScreenTest {
    @Test fun aChangedFactShowsItsEarlierWordings() {
        val f = FactStore.Fact("1", "هاتف جديد", FactStore.Kind.FACT, 0, 2,
            listOf(FactStore.Version("Realme C67", 0), FactStore.Version("Realme C67 بذاكرة 8", 1)))
        assertTrue(factLine(f).endsWith("سابقاً: Realme C67 بذاكرة 8 ← Realme C67"))
    }

    @Test fun factLabelsKeepStatusSeparateFromOrigin() {
        val f = FactStore.Fact("1", "معلومة", FactStore.Kind.FACT, 0, 0, source = "model")
        assertTrue(factLine(f).contains("الحالة: مؤكدة | المصدر: مستنتجة بواسطة النموذج"))
        assertTrue(factLine(f.copy(status = FactStore.Status.PROVISIONAL)).contains("الحالة: مؤقتة، غير مؤكدة"))
        assertTrue(factLine(f.copy(status = FactStore.Status.CONTRADICTED)).contains("الحالة: متعارضة"))
        assertTrue(factLine(f.copy(status = FactStore.Status.SUPERSEDED)).contains("الحالة: قديمة"))
        assertTrue(factLine(f.copy(source = "legacy-unknown")).contains("المصدر غير محدد"))
    }

    @Test fun backupStatusSaysWhereMemoryIs() {
        assertTrue(backupStatus(null).contains("داخل الهاتف"))
        assertTrue(backupStatus("content://x").contains("بعد كل رد"))
    }
    @Test fun unreadableAndRecoveredReadOnlyAreNotShownAsEmptyOrEditable() {
        assertTrue(factAvailability(loaded = false, writable = false).contains("لا يعني أنها فارغة"))
        assertTrue(factAvailability(loaded = true, writable = false).contains("مقروءة فقط"))
        assertEquals("", factAvailability(loaded = true, writable = true))
    }

}
