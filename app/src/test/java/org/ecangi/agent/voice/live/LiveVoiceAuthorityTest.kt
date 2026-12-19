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

    @Test fun anOppositeRequestWithTheSameWordsIsNotAuthorisedByTheOwnersSpeech() = runTest {
        val gate = LiveVoiceAuthority()
        gate.input("احذف الملف", testScheduler.currentTime)
        assertFalse(gate.claim("لا تحذف الملف") { testScheduler.currentTime })
    }
}
