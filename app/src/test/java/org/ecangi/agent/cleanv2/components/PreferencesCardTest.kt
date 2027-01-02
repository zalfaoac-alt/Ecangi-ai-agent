package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreferencesCardTest {
    @Test fun onlyPreferencesAreInTheCard() {
        val f = FactStore.Fact("a", "x", FactStore.Kind.PROFILE, 0, 0, slot = "pref:sources")
        assertTrue(likesLine(f)); assertFalse(likesLine(f.copy(slot = "name")))
    }
}
