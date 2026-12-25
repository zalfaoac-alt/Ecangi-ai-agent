package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.provider.ProviderMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModeTextTest {
    @Test fun heSeesExactlyTheThreeChoices() {
        assertEquals(ProviderMode.choices, ModeText.entries.map { it.mode })
        ProviderMode.choices.forEach { assertEquals(it, ModeText.of(it)?.mode) }
        assertNull(ModeText.of(ProviderMode.FREE_FIRST))
    }

    @Test fun onlyFreeNeedsAFreeServiceFirst() {
        assertEquals(listOf(true, true, false), ModeText.entries.map { it.selectable(freeReady = false) })
        assertEquals(listOf(true, true, true), ModeText.entries.map { it.selectable(freeReady = true) })
    }
}
