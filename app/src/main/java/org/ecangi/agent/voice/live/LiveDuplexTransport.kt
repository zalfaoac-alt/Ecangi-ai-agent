package org.ecangi.agent.voice.live

import android.Manifest
import androidx.annotation.RequiresPermission
import com.google.firebase.ai.type.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Explicit Live API transport: one receive collector, independent serial tool worker,
 * independent microphone/playback, and a serialized socket writer. Do not also call
 * startAudioConversation: that would consume the same receive stream.
 */
@OptIn(PublicPreviewAPI::class)
internal class LiveDuplexTransport(
    private val bufferMs: Int,
    private val authority: LiveVoiceAuthority,
    private val handle: suspend (FunctionCallPart) -> FunctionResponsePart,
    private val onTranscript: (Transcription?, Transcription?) -> Unit,
    private val onStatus: (LiveReadiness.Phase) -> Unit,
    private val clock: () -> Long,
    private val audioManager: android.media.AudioManager? = null
) {
    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    suspend fun run(session: LiveSession) = withContext(Dispatchers.IO) {
        coroutineScope {
            val audio = LivePcmAudio.open(bufferMs, audioManager)
            val writer = Mutex()
            val readiness = LiveReadiness()
            val pump = LiveToolPump(handle, { responses ->
                writer.withLock { session.sendFunctionResponse(responses) }
            }, readiness::toolBusy)
            val statusJob = launch {
                var previous: LiveReadiness.Phase? = null
                while (isActive) {
                    val phase = readiness.phase(clock(), audio.output.muted)
                    if (phase != previous) { previous = phase; onStatus(phase) }
                    delay(100)
                }
            }
            val toolJob = launch { pump.run() }
            val playbackJob = launch { audio.play() }
            val microphoneJob = launch {
                audio.capture({ true }, readiness::microphoneSilenced) { pcm ->
                    writer.withLock {
                        if (!audio.output.muted || audio.echoCancelled) {
                            session.sendAudioRealtime(InlineData(pcm, "audio/pcm;rate=16000"))
                            readiness.microphoneSent(clock())
                        }
                    }
                }
            }
            try {
                session.receive().collect { message ->
                    when (message) {
                        is LiveServerContent -> {
                            message.inputTranscription?.text?.let { authority.input(it, clock()) }
                            if (message.inputTranscription != null || message.outputTranscription != null)
                                onTranscript(message.inputTranscription, message.outputTranscription)
                            if (message.interrupted) audio.output.interrupt()
                            else message.content?.parts?.filterIsInstance<InlineDataPart>()
                                ?.filter { it.mimeType.startsWith("audio/pcm") }
                                ?.forEach { audio.output.offer(it.inlineData) }
                            if (message.turnComplete) {
                                audio.output.finishTurn()
                                authority.nextTurn()
                                readiness.turnComplete()
                            }
                        }
                        is LiveServerToolCall -> pump.submit(message.functionCalls)
                        is LiveServerToolCallCancellation -> pump.cancel(message.functionIds)
                        is LiveServerGoAway -> android.util.Log.i("EagleLive", "SERVER_GO_AWAY")
                        else -> Unit
                    }
                }
            } finally {
                pump.close()
                statusJob.cancel(); toolJob.cancel(); microphoneJob.cancel(); playbackJob.cancel()
                withContext(NonCancellable) {
                    joinAll(statusJob, toolJob, microphoneJob, playbackJob)
                    audio.close()
                }
            }
        }
    }
}
