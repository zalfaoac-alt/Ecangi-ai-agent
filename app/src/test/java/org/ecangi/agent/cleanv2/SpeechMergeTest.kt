package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class SpeechMergeTest {
    @Test fun aSentenceCutByAPauseIsOneRequest() {
        val m = SpeechMerge()
        m.add("افتحلي", 0); m.add("الكاميرا الأمامية", 900)
        assertNull(m.take(1_500))                                   // he may still be talking
        assertEquals("افتحلي الكاميرا الأمامية", m.take(900 + SpeechMerge.SETTLE_MS))
        assertFalse(m.active)
    }

    @Test fun tappingTheMicSendsAtOnceAndEmptyPiecesAreIgnored() {
        val m = SpeechMerge(); m.add("  ", 0); assertFalse(m.active)
        m.add("شو الطقس", 0); assertEquals("شو الطقس", m.take(10, force = true))
    }
}
