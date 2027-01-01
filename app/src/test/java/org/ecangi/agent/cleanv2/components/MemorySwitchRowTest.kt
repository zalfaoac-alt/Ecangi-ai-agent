package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.speaking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemorySwitchRowTest {
    @Test fun theRowSaysThatNothingWasDeleted() {
        assertEquals("Memory is on", speaking("en") { memorySwitchText(true) })
        assertTrue(speaking("ar") { memorySwitchText(false) }.contains("لم يُحذف شيء"))
    }
}
