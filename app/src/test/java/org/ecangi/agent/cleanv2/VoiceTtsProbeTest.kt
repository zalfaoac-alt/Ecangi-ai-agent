package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.ByteBuffer
import java.nio.ByteOrder

class VoiceTtsProbeTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun requiresARealNonemptyWavDataChunk() {
        val fixture = ByteBuffer.allocate(46).order(ByteOrder.LITTLE_ENDIAN)
        fixture.put("RIFF".toByteArray()).putInt(38).put("WAVEfmt ".toByteArray()).putInt(16)
        fixture.position(36)
        fixture.put("data".toByteArray()).putInt(2).putShort(13)
        val wav = temp.newFile("fixture.wav")
        wav.writeBytes(fixture.array())
        assertTrue(VoiceTtsProbe.pcmWave(wav))
        wav.writeBytes(fixture.array().copyOf(44))
        assertFalse(VoiceTtsProbe.pcmWave(wav))
    }
}
