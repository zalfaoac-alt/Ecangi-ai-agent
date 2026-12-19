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

    @Test fun blankSpeechOrBlankQuestionNeverAuthorizes() = runTest {
        val gate = LiveVoiceAuthority()
        gate.input("   ", 0L)
        assertFalse(gate.claim("   ") { 0L })
        gate.input("افتح الصور", 0L)
        assertFalse(gate.claim("") { 0L })
    }
    @Test fun anOldTranscriptCannotAuthorizeALaterRequest() = runTest {
        val gate = LiveVoiceAuthority()
        gate.input("افتح الصور", 0L)
        assertFalse(gate.claim("افتح الصور") { 13_000L })
    }
    @Test fun anOverlongTranscriptIsDroppedInsteadOfAuthorizing() = runTest {
        val gate = LiveVoiceAuthority()
        val long = "ا".repeat(4001)
        gate.input(long, 0L)
        assertFalse(gate.claim(long) { 0L })
    }
    @Test fun aRestatedOrRepeatedFragmentDoesNotDuplicateWords() = runTest {
        val gate = LiveVoiceAuthority()
        gate.input("Open the", 0L)
        gate.input("Open the photos", 10L)
        gate.input("photos", 20L)
        assertTrue(gate.claim("open the photos.") { 30L })
    }
    @Test fun speechAfterALongPauseStartsANewTranscript() = runTest {
        val gate = LiveVoiceAuthority()
        gate.input("افتح", 0L)
        gate.input("الصور", 6_000L)
        assertTrue(gate.claim("الصور") { 6_100L })
    }
    @Test fun startingANewTurnCancelsAClaimThatIsStillWaiting() = runTest {
        val gate = LiveVoiceAuthority()
        val waiting = async { gate.claim("افتح الصور") { testScheduler.currentTime } }
        runCurrent()
        gate.nextTurn()
        assertFalse(waiting.await())
    }
}
