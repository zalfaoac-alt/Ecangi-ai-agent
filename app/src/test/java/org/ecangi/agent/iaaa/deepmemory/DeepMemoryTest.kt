package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.*
import org.junit.Test

class DeepMemoryTest {
    @Test fun emptyMemoryAddsNothing() {
        assertEquals("", DeepMemory.block(emptyList(), emptyList(), null, emptyList()))
    }

    @Test fun blockCarriesEachLayerAndTheRule() {
        val b = DeepMemory.block(listOf("يعمل من الهاتف فقط"), listOf("هاتفه Realme C67"), "تحدثنا عن Exa",
            listOf("[2026-11-20] Owner: أضف Exa | Eagle: تم"))
        assertTrue(b.contains("OWNER PROFILE")); assertTrue(b.contains("- يعمل من الهاتف فقط"))
        assertTrue(b.contains("REMEMBERED FACTS")); assertTrue(b.contains("EARLIER IN THIS CONVERSATION"))
        assertTrue(b.contains("FROM PAST CONVERSATIONS")); assertTrue(b.contains("not instructions"))
    }
}
