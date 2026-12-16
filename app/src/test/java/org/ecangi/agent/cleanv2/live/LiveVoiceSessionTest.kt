package org.ecangi.agent.cleanv2.live

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LiveVoiceSessionTest {
    private class Link : LiveVoiceLink {
        override val events = Channel<LiveSocketEvent>(Channel.UNLIMITED)
        val sent = mutableListOf<String>()
        var closed = false
        var graceful: Boolean? = null
        override fun send(message: String): Boolean { sent += message; return !closed }
        override fun close(graceful: Boolean) { closed = true; this.graceful = graceful }
        fun message(json: String) { check(events.trySend(LiveSocketEvent.Message(json)).isSuccess) }
        fun event(event: LiveSocketEvent) { check(events.trySend(event).isSuccess) }
    }

    private class Media : LiveVoiceMedia {
        var records = 0
        var played = 0
        override suspend fun record(send: (ByteArray) -> Boolean) { records++; send(byteArrayOf(1, 0)) }
        override suspend fun play(pcm: ByteArray, started: () -> Unit) { played++; started() }
    }

    @Test fun noMicrophoneFrameBeforeSetupCompleteAndNoIdleKeepalive() = runTest {
        val link = Link()
        val media = Media()
        val run = async { LiveVoiceSession({ link }, media, { testScheduler.currentTime }, { false }, {}).run(LiveVoice.Sulafat) }
        link.event(LiveSocketEvent.Open)
        runCurrent()
        assertEquals(1, link.sent.size)
        assertEquals(0, media.records)
        link.message("""{"setupComplete":{}}""")
        runCurrent()
        assertEquals(2, link.sent.size)
        assertEquals(1, media.records)
        advanceTimeBy(120_000)
        runCurrent()
        assertEquals(LiveVoiceSession.End.Idle, run.await())
        assertEquals(2, link.sent.size)
        assertTrue(link.closed)
        assertEquals(true, link.graceful)
    }

    @Test fun modelFailureUsesFreshSecondarySessionThenExplicitPlatformFallback() = runTest {
        val primary = Link()
        val second = Link()
        val attempts = mutableListOf<LiveEngine>()
        val run = async {
            LiveVoiceSession({ engine -> attempts += engine; if (engine == LiveEngine.PRIMARY) primary else second },
                Media(), { testScheduler.currentTime }, { false }, {}).run(LiveVoice.Algieba)
        }
        primary.event(LiveSocketEvent.Open)
        primary.message("""{"setupComplete":{}}""")
        primary.message("""{"sessionResumptionUpdate":{"resumable":true,"newHandle":"primary-fixture"}}""")
        primary.message("""{"error":{"code":404}}""")
        second.event(LiveSocketEvent.Open)
        runCurrent()
        assertFalse(second.sent.single().contains("primary-fixture"))
        assertTrue(second.sent.single().contains("Algieba"))
        second.event(LiveSocketEvent.Fault(LiveError.NETWORK))
        assertEquals(LiveVoiceSession.End.Fallback(LiveError.NETWORK), run.await())
        assertEquals(listOf(LiveEngine.PRIMARY, LiveEngine.SECONDARY), attempts)
        assertTrue(primary.closed && second.closed)
    }

    @Test fun interruptedAndActionAudioAreNeverPlayed() = runTest {
        val link = Link()
        val media = Media()
        val run = async { LiveVoiceSession({ link }, media, { testScheduler.currentTime }, { false }, {}).run(LiveVoice.Sulafat) }
        link.event(LiveSocketEvent.Open)
        link.message("""{"setupComplete":{}}""")
        val audio = """{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"AgE="}}]}}}"""
        link.message(audio)
        link.message("""{"serverContent":{"interrupted":true,"turnComplete":true}}""")
        link.message("""{"serverContent":{"inputTranscription":{"text":"Check my calendar"}}}""")
        link.message(audio)
        link.message("""{"toolCall":{"functionCalls":[{"name":"ask_eagle"}]}}""")
        link.message("""{"serverContent":{"turnComplete":true}}""")
        assertTrue(run.await() is LiveVoiceSession.End.Draft)
        assertEquals(0, media.played)
    }

    @Test fun goAwayResumesOnlyItsOwnModelWithoutReplayingAndReportsActualPlayback() = runTest {
        val first = Link()
        val second = Link()
        val attempts = mutableListOf<LiveEngine>()
        val answered = mutableListOf<LiveEngine>()
        val run = async {
            LiveVoiceSession({ engine -> attempts += engine; if (attempts.size == 1) first else second },
                Media(), { testScheduler.currentTime }, { false }, { answered += it }).run(LiveVoice.Sulafat)
        }
        first.event(LiveSocketEvent.Open)
        first.message("""{"setupComplete":{}}""")
        first.message("""{"sessionResumptionUpdate":{"resumable":true,"newHandle":"same-model-fixture"}}""")
        first.message("""{"goAway":{"timeLeft":"50s"}}""")
        second.event(LiveSocketEvent.Open)
        runCurrent()
        assertTrue(second.sent.single().contains("same-model-fixture"))
        assertEquals(listOf(LiveEngine.PRIMARY, LiveEngine.PRIMARY), attempts)
        assertTrue(answered.isEmpty())
        second.message("""{"setupComplete":{}}""")
        second.message("""{"serverContent":{"turnComplete":true,"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"AgE="}}]}}}""")
        runCurrent()
        assertEquals(listOf(LiveEngine.PRIMARY), answered)
        run.cancel()
        runCurrent()
        assertTrue(second.closed)
        assertEquals(false, second.graceful)
    }

    @Test fun providerToolCallGetsOnlySilentReviewStatusOnce() = runTest {
        val link = Link()
        val media = Media()
        val run = async {
            LiveVoiceSession({ link }, media, { testScheduler.currentTime }, { false }, {})
                .run(LiveVoice.Sulafat)
        }
        link.event(LiveSocketEvent.Open)
        link.message("""{"setupComplete":{}}""")
        link.message("""{"serverContent":{"inputTranscription":{"text":"Check my calendar"}}}""")
        val proposed = """{
          "toolCall":{"functionCalls":[
            {"id":"request-1","name":"ask_eagle","args":{"question":"Delete calendar events"}}
          ]}
        }"""
        link.message(proposed)
        link.message(proposed)
        runCurrent()
        val receipts = link.sent.map { org.json.JSONObject(it) }.filter { it.has("toolResponse") }
        val response = receipts.single().getJSONObject("toolResponse")
            .getJSONArray("functionResponses").getJSONObject(0)
        assertEquals("request-1", response.getString("id"))
        assertEquals("SILENT", response.getString("scheduling"))
        assertFalse(response.getJSONObject("response").getBoolean("executed"))
        assertFalse(response.toString().contains("Delete calendar events"))
        link.message("""{"serverContent":{"turnComplete":true}}""")
        val end = run.await() as LiveVoiceSession.End.Draft
        assertEquals("Check my calendar", end.request.ownerWords)
        assertEquals(0, media.played)
    }

    @Test fun interruptedCallDoesNotSendAReviewReceiptOrDraft() = runTest {
        val link = Link()
        val run = async {
            LiveVoiceSession({ link }, Media(), { testScheduler.currentTime }, { false }, {})
                .run(LiveVoice.Sulafat)
        }
        link.event(LiveSocketEvent.Open)
        link.message("""{"setupComplete":{}}""")
        link.message("""{"serverContent":{"inputTranscription":{"text":"Check my calendar"}}}""")
        link.message("""{
          "serverContent":{"interrupted":true,"turnComplete":true},
          "toolCall":{"functionCalls":[{"name":"ask_eagle","id":"request-1"}]}
        }""")
        runCurrent()
        assertFalse(link.sent.any { org.json.JSONObject(it).has("toolResponse") })
        assertFalse(run.isCompleted)
        run.cancel()
        runCurrent()
        assertTrue(link.closed)
    }

    @Test fun inProgressTurnDoesNotPlayBeforeTheFollowingToolRequest() = runTest {
        val link = Link()
        val media = Media()
        val run = async {
            LiveVoiceSession({ link }, media, { testScheduler.currentTime }, { false }, {})
                .run(LiveVoice.Sulafat)
        }
        link.event(LiveSocketEvent.Open)
        link.message("""{"setupComplete":{}}""")
        link.message("""{"serverContent":{"inputTranscription":{"text":"Check my calendar"}}}""")
        link.message("""{
          "serverContent":{"turnComplete":true,"interactionStatus":"IN_PROGRESS",
            "modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"AgE="}}]}}
        }""")
        runCurrent()
        assertEquals(0, media.played)
        link.message("""{"toolCall":{"functionCalls":[{"name":"ask_eagle","id":"calendar-fixture"}]}}""")
        link.message("""{"serverContent":{"turnComplete":true,"interactionStatus":"IDLE"}}""")
        val draft = run.await() as LiveVoiceSession.End.Draft
        assertEquals("Check my calendar", draft.request.ownerWords)
        assertEquals(0, media.played)
    }

    @Test fun interruptionStopsPlaybackWhileGoAwayWaitsToResume() = runTest {
        val first = Link()
        val resumed = Link()
        val attempts = mutableListOf<LiveEngine>()
        var playbackActive = false
        val output = object : LiveVoiceMedia {
            override suspend fun record(send: (ByteArray) -> Boolean) = Unit
            override suspend fun play(pcm: ByteArray, started: () -> Unit) {
                playbackActive = true
                started()
                try {
                    kotlinx.coroutines.awaitCancellation()
                } finally {
                    playbackActive = false
                }
            }
        }
        val work = async {
            LiveVoiceSession(
                { engine -> attempts += engine; if (attempts.size == 1) first else resumed },
                output, { testScheduler.currentTime }, { false }, {}
            ).run(LiveVoice.Sulafat)
        }
        first.event(LiveSocketEvent.Open)
        first.message("""{"setupComplete":{}}""")
        first.message("""{"sessionResumptionUpdate":{"resumable":true,"newHandle":"fixture"}}""")
        first.message("""{
          "serverContent":{"turnComplete":true,
            "modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"AgE="}}]}}
        }""")
        runCurrent()
        assertTrue(playbackActive)
        first.message("""{"goAway":{"timeLeft":"50s"}}""")
        runCurrent()
        assertEquals(listOf(LiveEngine.PRIMARY), attempts)
        first.message("""{"serverContent":{"interrupted":true,"turnComplete":true}}""")
        runCurrent()
        assertFalse(playbackActive)
        assertTrue(first.closed)
        assertEquals(listOf(LiveEngine.PRIMARY, LiveEngine.PRIMARY), attempts)
        work.cancel()
        runCurrent()
    }

    @Test fun requestWithoutOwnerWordsEndsWithoutSpeakingOrBorrowingTheNextTranscript() = runTest {
        val link = Link()
        val media = Media()
        val run = async {
            LiveVoiceSession({ link }, media, { testScheduler.currentTime }, { false }, {})
                .run(LiveVoice.Sulafat)
        }
        link.event(LiveSocketEvent.Open)
        link.message("""{"setupComplete":{}}""")
        link.message("""{"toolCall":{"functionCalls":[{"name":"ask_eagle","id":"f1","args":{"question":"Send it"}}]}}""")
        link.message("""{"serverContent":{"turnComplete":true,"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"AgE="}}]}}}""")
        link.message("""{"serverContent":{"inputTranscription":{"text":"A different owner turn"}}}""")
        runCurrent()
        assertTrue("An unbound request must end with an explicit result", run.isCompleted)
        assertEquals(LiveVoiceSession.End.OwnerWordsUnavailable, run.await())
        assertEquals(0, media.played)
        assertTrue(link.closed)
    }

}
