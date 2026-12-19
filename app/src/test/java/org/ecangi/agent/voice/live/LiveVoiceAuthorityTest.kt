package org.ecangi.agent.voice.live

import kotlinx.coroutines.async
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class LiveVoiceAuthorityTest {
    @Test fun delayedTranscriptUnblocksWorkerAndOnlyOneClaimPerTurn() = runTest {
        val gate = LiveVoiceAuthority()
        val request = async { gate.claim("افتح تطبيق الصور الآن") { testScheduler.currentTime } }
        runCurrent()
        assertFalse(request.isCompleted)
        gate.input("افتح تطبيق ", testScheduler.currentTime)
        advanceTimeBy(100)
        gate.input("الصور الآن", testScheduler.currentTime)
        assertTrue(request.await())
        assertFalse(gate.claim("افتح تطبيق الصور الآن") { testScheduler.currentTime })
        gate.nextTurn()
        gate.input("كم صورة تظهر؟", testScheduler.currentTime)
        assertTrue(gate.claim("كم صورة تظهر") { testScheduler.currentTime })
    }
    @Test fun noTranscriptOrContradictoryTranscriptCannotAuthorize() = runTest {
        val gate = LiveVoiceAuthority()
        assertFalse(gate.claim("افتح الصور") { testScheduler.currentTime })
        gate.input("لا تفتح الصور", testScheduler.currentTime)
        assertFalse(gate.claim("افتح الصور") { testScheduler.currentTime })
    }
    @Test fun trailingWordsAndStaleTurnsCannotAuthorize() = runTest {
        val gate = LiveVoiceAuthority()
        gate.input("افتح الصور", testScheduler.currentTime)
        val work = async { gate.claim("افتح الصور") { testScheduler.currentTime } }
        runCurrent()
        advanceTimeBy(50)
        gate.input(" وليس الملفات", testScheduler.currentTime)
        assertFalse(work.await())
        gate.nextTurn()
        assertFalse(gate.claim("افتح الصور") { testScheduler.currentTime })
    }

    @Test fun heardSpeechAuthorisesOnlyTheRequestItMatchesAndOnlyOnce() {
        val gate = LiveVoiceAuthority()
        gate.input("ذكّرني بعد ساعتين بأن أتصل بالطبيب", 1_000)
        // A different request riding on the same recent speech is refused.
        assertFalse(gate.claimHeard("ابعث رسالة إلى أحمد تقول إنني موافق على العقد", 2_000))
        assertTrue(gate.claimHeard("ذكرني بعد ساعتين ان اتصل بالطبيب", 2_000))
        // The speech is spent: even the same request now needs its own approval.
        assertFalse(gate.claimHeard("ذكرني بعد ساعتين ان اتصل بالطبيب", 3_000))
    }

    @Test fun staleOrMissingSpeechNeverAuthorises() {
        val gate = LiveVoiceAuthority()
        assertFalse(gate.claimHeard("افتح تطبيق الصور", 1_000))
        gate.input("افتح تطبيق الصور", 1_000)
        assertFalse(gate.claimHeard("افتح تطبيق الصور", 40_000))
    }
}
