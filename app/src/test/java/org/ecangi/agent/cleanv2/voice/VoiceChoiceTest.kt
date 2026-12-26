package org.ecangi.agent.cleanv2.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceChoiceTest {
    @Test fun eachTapGivesTheNextVoiceThenThePhonesOwn() {
        val names = listOf("ar-a", "ar-b")
        assertEquals("ar-a", VoiceChoice.next(names, null))
        assertEquals("ar-b", VoiceChoice.next(names, "ar-a"))
        assertNull(VoiceChoice.next(names, "ar-b"))
        assertEquals("a removed voice starts over", "ar-a", VoiceChoice.next(names, "gone"))
        assertNull(VoiceChoice.next(emptyList(), null))
        assertEquals(emptyList<String>(), VoiceChoice.local(null, "ar"))
    }
}
