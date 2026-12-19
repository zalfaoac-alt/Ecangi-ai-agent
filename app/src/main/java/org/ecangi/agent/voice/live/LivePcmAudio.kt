package org.ecangi.agent.voice.live

import android.Manifest
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.Build
import android.os.SystemClock
import androidx.annotation.RequiresPermission
import kotlinx.coroutines.*

/** Local PCM I/O. No activity owns the recorder. Audio workers never execute Eagle tools. */
internal class LivePcmAudio private constructor(
    private val recorder: AudioRecord,
    private val track: AudioTrack,
    private val echo: AcousticEchoCanceler?,
    private val route: LiveAudioRoute? = null
) {
    // 80 ms of returned 24 kHz mono PCM16 before playout; separate from AudioTrack capacity.
    val output = LivePlaybackQueue(primingBytes = 80 * 48)
    /** With echo cancellation the microphone stays open while Eagle speaks, so the owner can interrupt. */
    val echoCancelled: Boolean get() = echo != null
    suspend fun capture(canSend: () -> Boolean, onSilenced: (Boolean) -> Unit, send: suspend (ByteArray) -> Unit) {
        val buffer = ByteArray(1280)
        recorder.startRecording()
        check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "MIC_NOT_RECORDING" }
        var wasSilenced = false
        try {
            while (currentCoroutineContext().isActive) {
                val size = recorder.read(buffer, 0, buffer.size, AudioRecord.READ_NON_BLOCKING)
                if (size < 0) error("MIC_READ_$size")
                val silenced = Build.VERSION.SDK_INT >= 29 && recorder.activeRecordingConfiguration?.isClientSilenced == true
                if (silenced != wasSilenced) { wasSilenced = silenced; onSilenced(silenced) }
                val open = !output.muted || echoCancelled
                if (size >= 2 && !silenced && open && canSend()) send(buffer.copyOf(size and -2))
                if (size < buffer.size) delay(10)
            }
        } finally { runCatching { recorder.stop() } }
    }

    private fun head(): Long = track.playbackHeadPosition.toLong() and 0xffffffffL
    suspend fun play() {
        var epoch = output.generation
        track.play()
        var base = head()
        var written = 0L
        var lastHead = base
        var lastProgress = SystemClock.elapsedRealtime()
        var emptySince = -1L
        try {
            while (currentCoroutineContext().isActive) {
                if (epoch != output.generation) {
                    track.pause(); track.flush(); track.play()
                    epoch = output.generation; base = head(); written = 0
                    lastHead = base; lastProgress = SystemClock.elapsedRealtime(); emptySince = -1
                }
                val packet = output.poll()
                if (packet != null) {
                    if (packet.generation != epoch) continue
                    emptySince = -1
                    var offset = 0
                    var lastWrite = SystemClock.elapsedRealtime()
                    while (offset < packet.data.size && epoch == output.generation) {
                        currentCoroutineContext().ensureActive()
                        val n = track.write(packet.data, offset, packet.data.size - offset, AudioTrack.WRITE_NON_BLOCKING)
                        if (n < 0) error("PCM_WRITE_$n")
                        if (n > 0) { offset += n; written += n / 2; lastWrite = SystemClock.elapsedRealtime() }
                        else {
                            check(SystemClock.elapsedRealtime() - lastWrite < 5000) { "PCM_WRITE_STALLED" }
                            delay(10)
                        }
                    }
                } else {
                    val h = head()
                    val played = (h - base) and 0xffffffffL
                    val now = SystemClock.elapsedRealtime()
                    if (h != lastHead) { lastHead = h; lastProgress = now }
                    if (played >= written) {
                        output.rebuffer(epoch)
                        if (emptySince < 0) emptySince = now
                        if (now - emptySince >= 120) output.drained(epoch)
                        lastProgress = now
                    } else {
                        emptySince = -1
                        check(now - lastProgress < 5000) { "PCM_PLAYBACK_STALLED" }
                    }
                    delay(10)
                }
            }
        } finally { runCatching { track.pause(); track.flush() } }
    }

    fun close() {
        runCatching { recorder.stop() }; runCatching { echo?.release() }
        runCatching { recorder.release() }; runCatching { track.release() }
        route?.restore()
    }
    companion object {
        @RequiresPermission(Manifest.permission.RECORD_AUDIO)
        fun open(bufferMs: Int, audioManager: android.media.AudioManager? = null): LivePcmAudio {
            val route = audioManager?.let { LiveAudioRoute(it) }
            val inputMin = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val outputMin = AudioTrack.getMinBufferSize(24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            require(inputMin > 0 && outputMin > 0) { "PCM_UNSUPPORTED" }
            route?.start()
            val recorder = runCatching { AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(16000)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(maxOf(inputMin, 2560)).build() }.getOrElse { route?.restore(); throw it }
            var track: AudioTrack? = null
            var echo: AcousticEchoCanceler? = null
            try {
                check(recorder.state == AudioRecord.STATE_INITIALIZED) { "MIC_INIT_FAILED" }
                val playback = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(24000)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(if (bufferMs == 0) outputMin else VoiceProfile.playbackBytes(bufferMs, outputMin))
                    .setTransferMode(AudioTrack.MODE_STREAM).build()
                track = playback
                check(playback.state == AudioTrack.STATE_INITIALIZED) { "PLAYBACK_INIT_FAILED" }
                echo = runCatching { if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(recorder.audioSessionId) else null }.getOrNull()
                // Creation alone does not establish that echo cancellation is enabled.
                val echoActive = runCatching {
                    echo?.let { it.enabled = true; it.enabled } == true
                }.getOrDefault(false)
                if (!echoActive) {
                    runCatching { echo?.release() }
                    echo = null
                }
                return LivePcmAudio(recorder, playback, echo, route)
            } catch (e: Exception) {
                runCatching { echo?.release() }; runCatching { recorder.release() }; runCatching { track?.release() }
                route?.restore()
                throw e
            }
        }
    }
}
