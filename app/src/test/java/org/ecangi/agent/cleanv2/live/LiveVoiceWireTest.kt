package org.ecangi.agent.cleanv2.live

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LiveVoiceWireTest {
    @Test fun setupUsesExplicitVoiceAudioAndOfficialOptionalFields() {
        val setup = JSONObject(LiveVoiceWire.setup(LiveEngine.PRIMARY, LiveVoice.Algieba, null)).getJSONObject("setup")
        assertEquals("models/gemini-4-live", setup.getString("model"))
        val generation = setup.getJSONObject("generationConfig")
        assertEquals("AUDIO", generation.getJSONArray("responseModalities").getString(0))
        assertEquals("Algieba", generation.getJSONObject("speechConfig").getJSONObject("voiceConfig")
            .getJSONObject("prebuiltVoiceConfig").getString("voiceName"))
        assertTrue(setup.has("inputAudioTranscription"))
        assertTrue(setup.has("outputAudioTranscription"))
        assertFalse(setup.getJSONObject("realtimeInputConfig").getJSONObject("automaticActivityDetection").getBoolean("disabled"))
        assertTrue(setup.getJSONObject("contextWindowCompression").has("slidingWindow"))
        assertFalse(setup.getJSONObject("sessionResumption").has("handle"))
        val tools = setup.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations")
        assertEquals(1, tools.length())
        assertEquals("ask_eagle", tools.getJSONObject(0).getString("name"))
        assertEquals("NON_BLOCKING", tools.getJSONObject(0).getString("behavior"))
    }

    @Test fun pcmFramesUse16kInputAndDecode24kOutput() {
        val frame = JSONObject(LiveVoiceWire.audio(byteArrayOf(2, 1))).getJSONObject("realtimeInput").getJSONObject("audio")
        assertEquals("audio/pcm;rate=16000", frame.getString("mimeType"))
        assertEquals("AgE=", frame.getString("data"))
        val parsed = LiveVoiceWire.parse("""{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"AgE="}}]}}}""")
        assertArrayEquals(byteArrayOf(2, 1), parsed.output.single())
    }

    @Test(expected = IllegalArgumentException::class)
    fun stereoOutputIsRejected() {
        LiveVoiceWire.parse("""{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000;channels=2","data":"AgE="}}]}}}""")
    }
}
