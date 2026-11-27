package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.BargeIn.Companion.Meaning
import org.junit.Assert.*
import org.junit.Test

class BargeInTest {
    private fun feed(vad: BargeIn.Vad, db: Double, n: Int) = (1..n).map { vad.feed(db) }.any { it }

    @Test fun hisVoiceAboveEaglesOwnSoundIsNoticedQuickly() {
        val vad = BargeIn.Vad()
        assertFalse(feed(vad, 50.0, 15))                    // calibration: what the phone hears of itself
        assertFalse(feed(vad, 55.0, 30))                    // Eagle's voice wobbling a little is not him
        assertTrue(feed(vad, 66.0, 15))                     // he speaks: noticed within ~0.3 s
    }

    @Test fun aShortKnockOrCoughDoesNotStopEagle() {
        val vad = BargeIn.Vad()
        feed(vad, 40.0, 15)
        assertFalse(feed(vad, 70.0, 5))                     // 100 ms bang
        assertFalse(feed(vad, 40.0, 20))
    }

    @Test fun aQuietRoomStillNeedsRealSpeech() {
        val vad = BargeIn.Vad(); feed(vad, 5.0, 15)
        assertEquals(45.0, vad.threshold, 0.001)           // never so sensitive that breathing counts
    }

    @Test fun loudnessIsMeasuredInDecibels() {
        assertEquals(0.0, BargeIn.db(ShortArray(320)), 0.0)
        assertEquals(60.0, BargeIn.db(ShortArray(320) { 1000 }), 0.01)
    }

    @Test fun whatHeSaysWhenCuttingIn() {
        for (t in listOf("وقّف", "إيجل وقف", "خلص", "stop", "arrête", "wa2ef", "khalas")) assertEquals(t, Meaning.STOP, BargeIn.meaning(t))
        assertEquals(Meaning.NEW_REQUEST, BargeIn.meaning("لا، افتح واتساب مش الكاميرا"))
        assertEquals(Meaning.NEW_REQUEST, BargeIn.meaning("وقف المنبه تبع بكرا"))    // a request that starts with the word
        assertEquals(Meaning.NOTHING, BargeIn.meaning(" ا "))
    }

    @Test fun whileEagleSpeaksTheFloorIsTheLoudEndOfItsOwnEcho() {
        val vad = BargeIn.Vad(calibrationFrames = 25, marginDb = 15.0, percentile = 0.9)
        (1..25).forEach { vad.feed(if (it % 5 == 0) 62.0 else 50.0) }        // its own voice peaks at 62 dB
        assertEquals(62.0, vad.floor, 0.001)
        assertFalse(feed(vad, 70.0, 20))                                         // louder bits of its own voice
        assertTrue(feed(vad, 80.0, 15))                                          // him, close to the phone
    }
}
