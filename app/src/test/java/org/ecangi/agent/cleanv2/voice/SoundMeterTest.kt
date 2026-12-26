package org.ecangi.agent.cleanv2.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class SoundMeterTest {
    private fun after(vararg levels: Float, times: Int = 10) =
        SoundMeter().apply { repeat(times) { levels.forEach(::add) } }.verdict()

    @Test fun aFlatLineMeansTheMicrophoneIsDead() = assertEquals(VoiceText.Key.NO_SOUND, after(-2f, -2f, -2f))
    @Test fun loudWithoutWordsMeansNoise() = assertEquals(VoiceText.Key.NOISY, after(8f, 9f, 7f))
    @Test fun ordinaryQuietMeansNobodySpoke() = assertEquals(VoiceText.Key.NOTHING_HEARD, after(-2f, 0f, 1f))
    @Test fun tooFewSignsBlameNothing() = assertEquals(VoiceText.Key.NOTHING_HEARD, after(-2f, times = 3))

    @Test fun theBarStaysBetweenEmptyAndFull() {
        assertEquals(0f, SoundMeter.bar(-50f), 0f)
        assertEquals(0.5f, SoundMeter.bar(4f), 0.001f)
        assertEquals(1f, SoundMeter.bar(60f), 0f)
    }
}
