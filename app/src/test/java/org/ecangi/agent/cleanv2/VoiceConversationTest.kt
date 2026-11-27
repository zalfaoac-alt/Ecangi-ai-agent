package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class VoiceConversationTest {
    @Test fun spokenTextHasNoMarkersOrMarkdown() {
        val s = VoiceConversation.speakable("**الدولار** اليوم 89,500 ليرة [1]. المصدر رسمي [S2, S3].")
        assertFalse(s.contains("[")); assertFalse(s.contains("*"))
        assertTrue(s.contains("89,500"))
    }
}
