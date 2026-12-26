package org.ecangi.agent.cleanv2.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceChoiceTest {
    @Test fun eachVoiceHasItsPlaceAndZeroIsThePhonesOwn() {
        val names = listOf("ar-a", "ar-b")
        assertEquals(listOf(1, 2), names.map { VoiceChoice.place(names, it) })
        assertEquals(0, VoiceChoice.place(names, null))
        assertEquals("a removed voice goes back to the phone's own", 0, VoiceChoice.place(names, "gone"))
        assertEquals(0, VoiceChoice.place(emptyList(), null))
        assertEquals(emptyList<String>(), VoiceChoice.local(null, "ar"))
    }
}
