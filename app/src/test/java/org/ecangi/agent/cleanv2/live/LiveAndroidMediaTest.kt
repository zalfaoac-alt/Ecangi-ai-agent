package org.ecangi.agent.cleanv2.live

import org.junit.Assert.*
import org.junit.Test

class LiveAndroidMediaTest {
    @Test fun recordingConvertsSignedPcm16ToLittleEndian() {
        val media = LiveAndroidMedia({ 1f }, { true })
        assertArrayEquals(byteArrayOf(0x02, 0x01, 0xff.toByte(), 0xff.toByte()),
            media.littleEndian(shortArrayOf(0x0102, -1, 33), 2))
    }
}
