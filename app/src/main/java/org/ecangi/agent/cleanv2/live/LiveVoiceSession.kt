package org.ecangi.agent.cleanv2.live

import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONException

internal interface LiveVoiceMedia {
    suspend fun record(send: (ByteArray) -> Boolean)
    suspend fun play(pcm: ByteArray, started: () -> Unit)
}

/** One owner-started session. Neither the model nor its tool arguments acquire authority here. */
internal class LiveVoiceSession(
    private val connect: (LiveEngine) -> LiveVoiceLink?,
    private val media: LiveVoiceMedia,
    private val now: () -> Long,
    private val muted: () -> Boolean,
    private val answered: (LiveEngine) -> Unit,
    private val outcome: (LiveEngine, LiveError?) -> Unit = { _, _ -> }
) {
    sealed interface End {
        data class Fallback(val reason: LiveError) : End
        data class Draft(val request: EagleLiveBridge.Draft) : End
        data object Idle : End
        data object OwnerWordsUnavailable : End
    }
    private sealed interface Result {
        data class Failed(val error: LiveError) : Result
        data class Resume(val handle: String) : Result
        data class HandOff(val draft: EagleLiveBridge.Draft?) : Result
    }

    private class AudioTransportFailure : IOException()

    private suspend inline fun platformAudio(block: () -> Unit) {
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IllegalStateException) {
            // AudioRecord/AudioTrack can become invalid after setup. Do not retry hardware as a model failure.
            throw LiveVoiceMediaFailure()
        }
    }

    private sealed interface Wake {
        data class Socket(val event: LiveSocketEvent?) : Wake
        data object PlaybackFinished : Wake
    }

    private companion object { const val MAX_REVIEW_CALLS = 64 }

    suspend fun run(voice: LiveVoice): End {
        var engine = LiveEngine.PRIMARY
        var handle: String? = null
        var resumed = false
        val reviewedCalls = mutableSetOf<String>()
        while (true) {
            val result = try {
                attempt(engine, voice, handle, reviewedCalls)
            } catch (_: AudioTransportFailure) {
                Result.Failed(LiveError.NETWORK)
            } catch (_: LiveVoiceMediaFailure) {
                Result.Failed(LiveError.MEDIA)
            }
            when (result) {
                is Result.HandOff -> return result.draft?.let { End.Draft(it) } ?: End.OwnerWordsUnavailable
                is Result.Resume -> if (!resumed) {
                    resumed = true
                    handle = result.handle
                } else return End.Fallback(LiveError.PROVIDER)
                is Result.Failed -> {
                    outcome(engine, result.error)
                    if (result.error == LiveError.IDLE) return End.Idle
                    val next = engine.next(result.error)
                    if (next == null || next == LiveEngine.ANDROID_TTS) return End.Fallback(result.error)
                    engine = next
                    handle = null // A provider handle is never reused across models.
                    resumed = false
                    reviewedCalls.clear()
                }
            }
        }
    }

    private fun acknowledgeReview(link: LiveVoiceLink, ids: List<String>, seen: MutableSet<String>): Boolean {
        val fresh = ids.distinct().filterNot(seen::contains)
        if (fresh.size > MAX_REVIEW_CALLS - seen.size) return false
        val sent = fresh.isEmpty() || link.send(LiveVoiceWire.reviewRequired(fresh))
        if (sent) seen.addAll(fresh)
        return sent
    }

    private data class OpenResult(val link: LiveVoiceLink?, val error: LiveError)

    private fun open(engine: LiveEngine): OpenResult = try {
        OpenResult(connect(engine), LiveError.CONFIG)
    } catch (_: IOException) {
        // Keep the classification, never the exception (it could contain a URL).
        OpenResult(null, LiveError.NETWORK)
    }

    private suspend fun attempt(
        engine: LiveEngine, voice: LiveVoice, handle: String?, reviewedCalls: MutableSet<String>
    ): Result = coroutineScope {
        val linkResult = open(engine)
        val link = linkResult.link ?: return@coroutineScope Result.Failed(linkResult.error)
        val bridge = EagleLiveBridge()
        val pcm = ByteArrayOutputStream()
        var record: Job? = null
        var playback: Job? = null
        var last = now()
        var ready = false
        var setupSent = false
        var resume: String? = null
        var handoff = false
        var invalidAudio = false
        var inFlight = false
        var goAway = false
        try {
            while (currentCoroutineContext().isActive) {
                val remaining = (LiveVoicePolicy.IDLE_MS - (now() - last)).coerceAtLeast(0)
                // The existing deadline detects a failed handshake until the provider confirms setup.
                val draining = playback.takeIf { goAway && !inFlight }
                val received = withTimeoutOrNull(remaining) {
                    if (draining == null) Wake.Socket(link.events.receiveCatching().getOrNull())
                    else select<Wake> {
                        // Keep receiving interrupts and faults before resuming the connection.
                        link.events.onReceiveCatching { Wake.Socket(it.getOrNull()) }
                        draining.onJoin { Wake.PlaybackFinished }
                    }
                } ?: return@coroutineScope Result.Failed(if (ready) LiveError.IDLE else LiveError.NETWORK)
                val event = when (received) {
                    is Wake.Socket -> received.event ?: return@coroutineScope Result.Failed(LiveError.NETWORK)
                    Wake.PlaybackFinished ->
                        return@coroutineScope resume?.let { Result.Resume(it) } ?: Result.Failed(LiveError.NETWORK)
                }
                when (event) {
                    LiveSocketEvent.Open -> {
                        if (setupSent) return@coroutineScope Result.Failed(LiveError.CONFIG)
                        if (!link.send(LiveVoiceWire.setup(engine, voice, handle)))
                            return@coroutineScope Result.Failed(LiveError.NETWORK)
                        setupSent = true
                    }
                    is LiveSocketEvent.Fault -> return@coroutineScope Result.Failed(event.error)
                    is LiveSocketEvent.Message -> {
                        val u = LiveVoiceWire.parse(event.value)
                        u.error?.let { return@coroutineScope Result.Failed(it) }
                        if (u.ready) {
                            if (!setupSent || ready) return@coroutineScope Result.Failed(LiveError.CONFIG)
                            ready = true
                            last = now()
                            record = launch {
                                platformAudio {
                                    media.record {
                                        if (!link.send(LiveVoiceWire.audio(it))) throw AudioTransportFailure()
                                        true
                                    }
                                }
                            }
                        }
                        if (!ready) return@coroutineScope Result.Failed(LiveError.CONFIG)
                        if (u.handleUpdate) resume = u.handle
                        goAway = goAway || u.goAway
                        if (!u.ownerWords.isNullOrBlank() || u.activeOutput || u.askedEagle) {
                            last = now()
                            inFlight = true
                        }
                        if (u.interrupted || u.cancelled || u.unknownTool) {
                            playback?.cancelAndJoin()
                            pcm.reset()
                            invalidAudio = true
                        }
                        handoff = handoff || u.askedEagle
                        if (!invalidAudio && !acknowledgeReview(link, u.reviewCallIds, reviewedCalls))
                            return@coroutineScope Result.Failed(LiveError.PROVIDER)
                        bridge.receive(u, now())?.let { return@coroutineScope Result.HandOff(it) }
                        if (!invalidAudio && !handoff && !muted()) for (chunk in u.output) {
                            // Bound native output buffering. 5 minutes max PCM16 mono at 24 kHz.
                            if (chunk.size > 14_400_000 - pcm.size()) return@coroutineScope Result.Failed(LiveError.MEDIA)
                            pcm.write(chunk)
                        }
                        if (u.turnComplete) {
                            // Later transcription is not attributable to this completed tool request.
                            if (handoff && !invalidAudio) return@coroutineScope Result.HandOff(null)
                            playback?.cancelAndJoin()
                            if (!invalidAudio && !handoff && pcm.size() != 0 && !muted()) {
                                val audio = pcm.toByteArray()
                                playback = launch {
                                    platformAudio { media.play(audio) { answered(engine); outcome(engine, null) } }
                                }
                            }
                            pcm.reset()
                            handoff = false
                            invalidAudio = false
                            inFlight = false
                        }
                        if (goAway && !inFlight && playback == null) {
                            return@coroutineScope resume?.let { Result.Resume(it) } ?: Result.Failed(LiveError.NETWORK)
                        }
                    }
                }
            }
            Result.Failed(LiveError.STOPPED)
        } catch (e: CancellationException) {
            throw e
        } catch (_: JSONException) {
            Result.Failed(LiveError.PROVIDER)
        } catch (_: IllegalArgumentException) {
            Result.Failed(LiveError.PROVIDER)
        } catch (_: IllegalStateException) {
            Result.Failed(LiveError.MEDIA)
        } finally {
            record?.cancel()
            playback?.cancel()
            link.close(graceful = currentCoroutineContext().isActive)
        }
    }
}
