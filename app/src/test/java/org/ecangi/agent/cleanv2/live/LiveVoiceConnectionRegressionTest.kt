package org.ecangi.agent.cleanv2.live

import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LiveVoiceConnectionRegressionTest {
    private class Link : LiveVoiceLink {
        override val events = Channel<LiveSocketEvent>(Channel.UNLIMITED)
        var closed = false
        var acceptsAudio = true
        var acceptsSetup = true
        override fun send(message: String) = !closed &&
            (acceptsAudio || !org.json.JSONObject(message).has("realtimeInput")) &&
            (acceptsSetup || !org.json.JSONObject(message).has("setup"))
        override fun close(graceful: Boolean) {
            closed = true
        }

        fun emit(event: LiveSocketEvent) {
            check(events.trySend(event).isSuccess)
        }
    }

    private class NoMedia : LiveVoiceMedia {
        override suspend fun record(send: (ByteArray) -> Boolean) = error("Setup was not completed")
        override suspend fun play(pcm: ByteArray, started: () -> Unit) = error("No model produced audio")
    }

    @Test
    fun unopenedSetupDeadlineUsesTheNextModelWithoutStartingAudio() = runTest {
        val primary = Link()
        val secondary = Link()
        val attempts = mutableListOf<LiveEngine>()
        val session = LiveVoiceSession(
            connect = { engine ->
                attempts += engine
                if (engine == LiveEngine.PRIMARY) primary else secondary
            },
            media = NoMedia(),
            now = { testScheduler.currentTime },
            muted = { false },
            answered = { error("No model answered") }
        )
        val work = async { session.run(LiveVoice.Sulafat) }
        primary.emit(LiveSocketEvent.Open)
        runCurrent()
        advanceTimeBy(LiveVoicePolicy.IDLE_MS)
        runCurrent()
        assertTrue(primary.closed)
        assertEquals(listOf(LiveEngine.PRIMARY, LiveEngine.SECONDARY), attempts)
        secondary.emit(LiveSocketEvent.Fault(LiveError.AUTH))
        assertEquals(LiveVoiceSession.End.Fallback(LiveError.AUTH), work.await())
        assertTrue(secondary.closed)
    }

    @Test
    fun synchronousNetworkFailureUsesTheNextModelButSharedQuotaDoesNotLoop() = runTest {
        val secondary = Link()
        val attempts = mutableListOf<LiveEngine>()
        val outcomes = mutableListOf<Pair<LiveEngine, LiveError?>>()
        val session = LiveVoiceSession(
            connect = { engine ->
                attempts += engine
                if (engine == LiveEngine.PRIMARY) throw IOException("Synthetic connect failure")
                secondary
            },
            media = NoMedia(),
            now = { testScheduler.currentTime },
            muted = { false },
            answered = { error("No model answered") },
            outcome = { engine, error -> outcomes += engine to error }
        )
        val work = async { session.run(LiveVoice.Algieba) }
        runCurrent()
        secondary.emit(LiveSocketEvent.Fault(LiveError.QUOTA))
        assertEquals(LiveVoiceSession.End.Fallback(LiveError.QUOTA), work.await())
        assertEquals(listOf(LiveEngine.PRIMARY, LiveEngine.SECONDARY), attempts)
        assertEquals(
            listOf(LiveEngine.PRIMARY to LiveError.NETWORK, LiveEngine.SECONDARY to LiveError.QUOTA),
            outcomes
        )
        assertTrue(secondary.closed)
    }

    @Test
    fun rejectedMicrophoneFrameIsANetworkFailureAndUsesSecondaryModel() = runTest {
        val primary = Link().apply { acceptsAudio = false }
        val secondary = Link()
        val attempts = mutableListOf<LiveEngine>()
        val outcomes = mutableListOf<Pair<LiveEngine, LiveError?>>()
        val recording = object : LiveVoiceMedia {
            override suspend fun record(send: (ByteArray) -> Boolean) {
                if (!send(byteArrayOf(1, 0))) throw LiveVoiceMediaFailure()
            }

            override suspend fun play(pcm: ByteArray, started: () -> Unit) =
                error("No model produced audio")
        }
        val session = LiveVoiceSession(
            connect = { engine ->
                attempts += engine
                if (engine == LiveEngine.PRIMARY) primary else secondary
            },
            media = recording,
            now = { testScheduler.currentTime },
            muted = { false },
            answered = { error("No model answered") },
            outcome = { engine, error -> outcomes += engine to error }
        )
        val work = async { session.run(LiveVoice.Sulafat) }
        primary.emit(LiveSocketEvent.Open)
        primary.emit(LiveSocketEvent.Message("""{"setupComplete":{}}"""))
        runCurrent()
        assertEquals(listOf(LiveEngine.PRIMARY, LiveEngine.SECONDARY), attempts)
        assertEquals(listOf(LiveEngine.PRIMARY to LiveError.NETWORK), outcomes)
        assertTrue(primary.closed)
        secondary.emit(LiveSocketEvent.Fault(LiveError.AUTH))
        assertEquals(LiveVoiceSession.End.Fallback(LiveError.AUTH), work.await())
    }

    @Test
    fun closedSocketRejectingSetupUsesTheNextModelWithoutStartingAudio() = runTest {
        val primary = Link().apply { acceptsSetup = false }
        val secondary = Link()
        val attempts = mutableListOf<LiveEngine>()
        val outcomes = mutableListOf<Pair<LiveEngine, LiveError?>>()
        val session = LiveVoiceSession(
            connect = { engine ->
                attempts += engine
                if (engine == LiveEngine.PRIMARY) primary else secondary
            },
            media = NoMedia(),
            now = { testScheduler.currentTime },
            muted = { false },
            answered = { error("No model answered") },
            outcome = { engine, error -> outcomes += engine to error }
        )
        val work = async { session.run(LiveVoice.Sulafat) }
        primary.emit(LiveSocketEvent.Open)
        runCurrent()
        assertTrue(primary.closed)
        assertEquals(listOf(LiveEngine.PRIMARY, LiveEngine.SECONDARY), attempts)
        assertEquals(listOf(LiveEngine.PRIMARY to LiveError.NETWORK), outcomes)
        secondary.emit(LiveSocketEvent.Fault(LiveError.AUTH))
        assertEquals(LiveVoiceSession.End.Fallback(LiveError.AUTH), work.await())
        assertTrue(secondary.closed)
    }

    @Test
    fun platformMicrophoneStateFailureFallsBackWithoutRetryingHardware() = runTest {
        val link = Link()
        val attempts = mutableListOf<LiveEngine>()
        val outcomes = mutableListOf<Pair<LiveEngine, LiveError?>>()
        val media = object : LiveVoiceMedia {
            override suspend fun record(send: (ByteArray) -> Boolean) {
                throw IllegalStateException("Synthetic audio platform start failure")
            }

            override suspend fun play(pcm: ByteArray, started: () -> Unit) =
                error("No output expected")
        }
        val session = LiveVoiceSession(
            connect = { engine -> attempts += engine; link },
            media = media,
            now = { testScheduler.currentTime },
            muted = { false },
            answered = { error("Nothing answered") },
            outcome = { engine, error -> outcomes += engine to error }
        )
        val result = async { session.run(LiveVoice.Sulafat) }
        link.emit(LiveSocketEvent.Open)
        link.emit(LiveSocketEvent.Message("""{"setupComplete":{}}"""))
        assertEquals(LiveVoiceSession.End.Fallback(LiveError.MEDIA), result.await())
        assertEquals(listOf(LiveEngine.PRIMARY), attempts)
        assertEquals(listOf(LiveEngine.PRIMARY to LiveError.MEDIA), outcomes)
        assertTrue(link.closed)
    }

    @Test
    fun platformPlaybackStateFailureDoesNotClaimAnAnswer() = runTest {
        val link = Link()
        val media = object : LiveVoiceMedia {
            override suspend fun record(send: (ByteArray) -> Boolean) = Unit
            override suspend fun play(pcm: ByteArray, started: () -> Unit) {
                throw IllegalStateException("Synthetic audio platform play failure")
            }
        }
        val outcomes = mutableListOf<Pair<LiveEngine, LiveError?>>()
        val session = LiveVoiceSession(
            connect = { link },
            media = media,
            now = { testScheduler.currentTime },
            muted = { false },
            answered = { error("Playback did not start") },
            outcome = { engine, error -> outcomes += engine to error }
        )
        val result = async { session.run(LiveVoice.Algieba) }
        link.emit(LiveSocketEvent.Open)
        link.emit(LiveSocketEvent.Message("""{"setupComplete":{}}"""))
        link.emit(LiveSocketEvent.Message(
            """{"serverContent":{"turnComplete":true,"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"AgE="}}]}}}"""
        ))
        assertEquals(LiveVoiceSession.End.Fallback(LiveError.MEDIA), result.await())
        assertEquals(listOf(LiveEngine.PRIMARY to LiveError.MEDIA), outcomes)
        assertTrue(link.closed)
    }

}
