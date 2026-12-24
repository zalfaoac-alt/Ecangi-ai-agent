package org.ecangi.agent.cleanv2.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceOutputTest {
    @Test fun shortTextIsOnePiece() {
        assertEquals(listOf("مرحبا"), VoiceOutput.chunks("مرحبا"))
    }

    @Test fun longTextIsSplitBelowTheLimitWithoutLosingWords() {
        val text = (1..800).joinToString(" ") { "كلمة$it." }
        val parts = VoiceOutput.chunks(text, 500)
        assertTrue(parts.size > 1)
        assertTrue(parts.all { it.length <= 500 })
        assertEquals(text.split(" ").size, parts.joinToString(" ").split(" ").size)
    }
}
