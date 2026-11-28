package org.ecangi.agent.cleanv2

import android.speech.SpeechRecognizer
import org.ecangi.agent.cleanv2.VoiceReadinessReport.*
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceSyntheticSttProbeTest {
    @Test fun fullReadAndSilenceResultAreDifferentObservations() {
        val proven = VoiceSyntheticSttProbe.rows("ar", RecordedVoiceRecognition.Result(null, true, SpeechRecognizer.ERROR_NO_MATCH))
        assertEquals(listOf(Status.PASS, Status.PASS), proven.map { it.status })
        val ignored = VoiceSyntheticSttProbe.rows("ar", RecordedVoiceRecognition.Result("unexpected", false))
        assertEquals(listOf(Status.INCONCLUSIVE, Status.INCONCLUSIVE), ignored.map { it.status })
        val hallucinated = VoiceSyntheticSttProbe.rows("ar", RecordedVoiceRecognition.Result("unexpected", true))
        assertEquals(listOf(Status.PASS, Status.FAIL), hallucinated.map { it.status })
        assertEquals(Status.INCONCLUSIVE, VoiceSyntheticSttProbe.deferred("ar").status)
        val missingPack = VoiceSyntheticSttProbe.rows("ar", RecordedVoiceRecognition.Result(null, false,
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)).first()
        assertEquals(Status.FAIL, missingPack.status)
        assertEquals(Advice.DOWNLOAD, missingPack.advice)
    }
}
