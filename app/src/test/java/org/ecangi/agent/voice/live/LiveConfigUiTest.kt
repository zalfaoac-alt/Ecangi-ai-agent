package org.ecangi.agent.voice.live

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.StringReader

class LiveConfigUiTest {
    @Test fun preservesUnicodeAndWhitespace() {
        val raw = " \uFEFF{\"label\":\"عربي\"}\n"
        assertEquals(raw, LiveConfigUi.readConfig(StringReader(raw)))
    }
    @Test fun acceptsExactMaximumAcrossMultipleReads() {
        val raw = "x".repeat(65536)
        assertEquals(raw, LiveConfigUi.readConfig(StringReader(raw)))
    }
    @Test(expected = IllegalArgumentException::class)
    fun rejectsOversizedInput() {
        LiveConfigUi.readConfig(StringReader("x".repeat(65537)))
    }
    @Test fun emptyReaderReturnsEmptyInputForParserValidation() {
        assertEquals("", LiveConfigUi.readConfig(StringReader("")))
    }
}
