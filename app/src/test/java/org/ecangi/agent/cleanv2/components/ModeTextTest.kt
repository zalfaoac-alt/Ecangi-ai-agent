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

    @Test fun freeOnlySaysWhatItMeansWhenNoFreeServiceIsReady() {
        assertEquals(ModeText.entries.map { it.help }, ModeText.entries.map { it.helpNow(freeReady = true) })
        assertEquals(listOf(ModeText.FREE), ModeText.entries.filter { it.helpNow(freeReady = false) != it.help })
    }
}
