package org.ecangi.agent.voice.live

import org.junit.Assert.*
import org.junit.Test

class VoiceProfileTest {
    @Test fun defaultVoiceIsWarmFemalePreset() { assertEquals("Sulafat", VoiceProfile.voice(0)) }
    @Test fun alternateVoiceAndOriginalAreAvailable() {
        assertEquals("Vindemiatrix", VoiceProfile.voice(1))
        assertNull(VoiceProfile.voice(2))
    }
    @Test fun masculineVoiceDoesNotInheritFemininePrompt() {
        assertEquals("Charon", VoiceProfile.voice(3))
        assertFalse(VoiceProfile.instruction(VoiceProfile.Language.MSA, "Charon").contains("أنثوية"))
    }
    @Test fun originalBufferIsUnchanged() { assertEquals(0, VoiceProfile.bufferMs(0)) }
    @Test fun bufferModesRespectPcmFormat() {
        assertEquals(24000, VoiceProfile.playbackBytes(VoiceProfile.bufferMs(1), 4096))
        assertEquals(48000, VoiceProfile.playbackBytes(VoiceProfile.bufferMs(2), 4096))
    }
    @Test fun extendedBufferModesRespectPcmFormat() {
        assertEquals(1500, VoiceProfile.bufferMs(3))
        assertEquals(2000, VoiceProfile.bufferMs(4))
        assertEquals(3000, VoiceProfile.bufferMs(5))
        assertEquals(72000, VoiceProfile.playbackBytes(1500, 4096))
        assertEquals(96000, VoiceProfile.playbackBytes(2000, 4096))
        assertEquals(144000, VoiceProfile.playbackBytes(3000, 4096))
    }
    @Test fun extendedBufferHonorsDeviceMinimum() {
        assertEquals(150002, VoiceProfile.playbackBytes(3000, 150001))
    }
    @Test(expected=IllegalArgumentException::class) fun rejectsUnsupportedCapacity() {
        VoiceProfile.playbackBytes(5000, 4096)
    }
    @Test fun deviceMinimumAndFrameAlignmentAreRespected() {
        assertEquals(50002, VoiceProfile.playbackBytes(500, 50001))
    }
    @Test(expected=IllegalArgumentException::class) fun invalidMinimumRejected() { VoiceProfile.playbackBytes(500, -2) }
    @Test fun dialectIsGeneralAndStyleIsMature() {
        val prompt = VoiceProfile.instruction(VoiceProfile.Language.LEBANESE, "Sulafat")
        assertTrue(prompt.contains("اللبنانية المحكية العادية"))
        assertTrue(prompt.contains("بلا تقليد منطقة"))
        assertTrue(prompt.contains("ناضجة وهادئة ودافئة وناعمة"))
        assertFalse(prompt.contains("البيروتية"))
    }
    @Test fun originalMsaPromptHasNoNewStyle() {
        val prompt = VoiceProfile.instruction(VoiceProfile.Language.MSA, null)
        assertTrue(prompt.contains("بالعربية الفصحى فقط"))
        assertFalse(prompt.contains("ناضجة"))
    }
}
