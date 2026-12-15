package org.ecangi.agent.cleanv2.live

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.PlaybackParams
import android.media.audiofx.AcousticEchoCanceler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal class LiveVoiceMediaFailure : IllegalStateException("Live audio unavailable")

internal class LiveAndroidMedia(private val rate: () -> Float, private val cutIn: () -> Boolean) : LiveVoiceMedia {
    companion object {
        const val INPUT_CHANNEL = AudioFormat.CHANNEL_IN_MONO
        const val OUTPUT_CHANNEL = AudioFormat.CHANNEL_OUT_MONO
        const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
        const val BYTES_PER_FRAME = LiveVoicePolicy.CHANNELS * LiveVoicePolicy.SAMPLE_BITS / 8
    }
    @Volatile private var playing = false

    override suspend fun record(send: (ByteArray) -> Boolean) = withContext(Dispatchers.IO) {
        val hz = LiveVoicePolicy.INPUT_HZ
        val minimum = AudioRecord.getMinBufferSize(hz, INPUT_CHANNEL, ENCODING)
        if (minimum <= 0) throw LiveVoiceMediaFailure()
        val microphone = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, hz, INPUT_CHANNEL, ENCODING, minimum * 2)
        } catch (_: SecurityException) {
            throw LiveVoiceMediaFailure()
        }
        try {
            if (microphone.state != AudioRecord.STATE_INITIALIZED) throw LiveVoiceMediaFailure()
            val echo = if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(microphone.audioSessionId) else null
            try {
                echo?.setEnabled(true)
                microphone.startRecording()
                val samples = ShortArray(hz / 50)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = microphone.read(samples, 0, samples.size, AudioRecord.READ_NON_BLOCKING)
                    if (count < 0) throw LiveVoiceMediaFailure()
                    if (count == 0) delay(10)
                    else if ((!playing || cutIn()) && !send(littleEndian(samples, count))) throw LiveVoiceMediaFailure()
                }
            } finally {
                try {
                    if (microphone.recordingState == AudioRecord.RECORDSTATE_RECORDING) microphone.stop()
                } finally { echo?.release() }
            }
        } finally { microphone.release() }
    }

    override suspend fun play(pcm: ByteArray, started: () -> Unit) {
        val track = try { output(pcm.size) } catch (_: RuntimeException) { throw LiveVoiceMediaFailure() }
        try {
            playing = true
            withContext(Dispatchers.IO) {
                if (track.state == AudioTrack.STATE_UNINITIALIZED ||
                    track.write(pcm, 0, pcm.size, AudioTrack.WRITE_BLOCKING) != pcm.size) throw LiveVoiceMediaFailure()
                track.playbackParams = PlaybackParams().allowDefaults().setSpeed(rate())
                track.play()
                while (track.playbackHeadPosition == 0) {
                    currentCoroutineContext().ensureActive()
                    delay(10)
                }
            }
            started()
            withContext(Dispatchers.IO) {
                while (track.playbackHeadPosition < pcm.size / BYTES_PER_FRAME) delay(10)
            }
        } finally {
            playing = false
            try { if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.pause(); track.flush() }
            finally { track.release() }
        }
    }

    private fun output(size: Int) = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .setAudioFormat(AudioFormat.Builder().setEncoding(ENCODING).setSampleRate(LiveVoicePolicy.OUTPUT_HZ)
            .setChannelMask(OUTPUT_CHANNEL).build())
        .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(size).build()

    internal fun littleEndian(samples: ShortArray, count: Int): ByteArray = ByteArray(count * BYTES_PER_FRAME).also { bytes ->
        for (i in 0 until count) {
            bytes[i * 2] = samples[i].toByte()
            bytes[i * 2 + 1] = (samples[i].toInt() ushr 8).toByte()
        }
    }
}
