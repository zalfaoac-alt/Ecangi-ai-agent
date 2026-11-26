package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Test

class KeyStatusTextTest {
    @Test fun showsStatusNeverTheKey() {
        assertEquals("Gemini key: saved", KeyStatusText.line("Gemini", true))
        assertEquals("DeepSeek key: missing", KeyStatusText.line("DeepSeek", false))
    }
}
