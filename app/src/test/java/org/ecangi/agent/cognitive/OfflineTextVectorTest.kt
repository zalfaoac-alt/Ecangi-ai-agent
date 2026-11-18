package org.ecangi.agent.cognitive

import org.junit.Assert.*
import org.junit.Test

class OfflineTextVectorTest {
    @Test fun deterministicAndFiniteWithoutNetworkOrApiKeys() {
        val original = OfflineTextVector.embed("إدارة المخزون في المستودع")
        assertArrayEquals(original, OfflineTextVector.embed("إدارة المخزون في المستودع"), 0f)
        assertEquals(OfflineTextVector.DIMENSIONS, original.size)
        assertTrue(original.all { it.isFinite() })
    }

    @Test fun relatedTextScoresAboveUnrelatedText() {
        val target = "warehouse inventory barcode and shipping records"
        assertTrue(
            OfflineTextVector.similarity(target, "warehouse barcode inventory records") >
            OfflineTextVector.similarity(target, "orchard cherry trees fertilizer irrigation")
        )
    }

    @Test fun emptyTextDoesNotCreateFakeSemanticEvidence() {
        assertEquals(0.0, OfflineTextVector.similarity("", "warehouse inventory"), 0.0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsExcessivelyLargeUntrustedSource() {
        OfflineTextVector.embed("x".repeat(12001))
    }
}
