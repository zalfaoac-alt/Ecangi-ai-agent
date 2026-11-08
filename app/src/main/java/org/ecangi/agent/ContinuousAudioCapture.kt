package org.ecangi.agent

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext
import kotlin.math.sqrt

/**
 * One microphone owner per capture. All hardware calls and disk I/O occur on Dispatchers.IO.
 * Cancellation and explicit Stop converge on the same finally/release path.
 */
class ContinuousAudioCapture(private val context: Context) {
    private val stopRequested = AtomicBoolean(false)
    private val active = AtomicBoolean(false)

    fun stop() { stopRequested.set(true) }
    fun isCapturing(): Boolean = active.get()

    suspend fun record(onStarted: suspend () -> Unit, onLevel: suspend (Float) -> Unit): File =
        withContext(Dispatchers.IO) {
            check(active.compareAndSet(false, true)) { "Microphone already active" }
            stopRequested.set(false)
            var recorder: AudioRecord? = null
            var output: File? = null
            var completed = false
            try {
                check(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED) { "Microphone permission denied" }
                val rate = 16000
                val minBuffer = AudioRecord.getMinBufferSize(
                    rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                check(minBuffer > 0) { "Unsupported microphone configuration" }
                val record = AudioRecord(MediaRecorder.AudioSource.MIC, rate,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minBuffer * 2, 4096))
                recorder = record
                check(record.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord initialization failed" }
                record.startRecording()
                check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    "Microphone failed to start recording"
                }
                output = File(context.cacheDir, "voice-capture-${System.nanoTime()}.pcm")
                onStarted()
                val buffer = ByteArray(maxOf(minBuffer, 4096))
                val started = SystemClock.elapsedRealtime()
                var lastLevel = 0L
                var bytesWritten = 0L
                FileOutputStream(output).use { stream ->
                    while (!stopRequested.get()) {
                        coroutineContext.ensureActive()
                        if (SystemClock.elapsedRealtime() - started >= 120_000L) break
                        val count = record.read(buffer, 0, buffer.size, AudioRecord.READ_NON_BLOCKING)
                        when {
                            count > 0 -> {
                                stream.write(buffer, 0, count)
                                bytesWritten += count
                                val now = SystemClock.elapsedRealtime()
                                if (now - lastLevel >= 80L) {
                                    lastLevel = now
                                    var sum = 0.0
                                    val samples = count / 2
                                    for (i in 0 until samples) {
                                        val low = buffer[2 * i].toInt() and 0xff
                                        val high = buffer[2 * i + 1].toInt()
                                        val normalized = ((high shl 8) or low).toShort().toInt() / 32768.0
                                        sum += normalized * normalized
                                    }
                                    onLevel((sqrt(if (samples > 0) sum / samples else 0.0) * 6.0)
                                        .coerceIn(0.0, 1.0).toFloat())
                                }
                            }
                            count == 0 -> kotlinx.coroutines.delay(15)
                            else -> error("AudioRecord read error: $count")
                        }
                    }
                }
                check(bytesWritten > 0L) { "No microphone audio captured" }
                completed = true
            } finally {
                try { if (recorder?.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop() }
                catch (_: Exception) {}
                try { recorder?.release() } finally { active.set(false) }
                if (!completed) output?.delete()
            }
            check(completed)
            output ?: error("Recording output missing")
        }
}
