package org.ecangi.agent

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Isolated PCM capture prototype. NOT wired to the production voice button:
 * AudioRecord captures audio but does not provide speech-to-text.
 * Output is private app-cache PCM (16 kHz, mono, signed 16-bit little-endian).
 */
class ContinuousAudioCapture(
    private val context: Context,
    private val onComplete: (File, Long) -> Unit,
    private val onLevel: (Float) -> Unit = {},
    private val onError: (String) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private val capturing = AtomicBoolean(false)
    private val stopRequested = AtomicBoolean(false)
    @Volatile private var recorder: AudioRecord? = null
    @Volatile private var worker: Thread? = null

    fun start(): Boolean {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED) {
            onError("Microphone permission denied")
            return false
        }
        if (!capturing.compareAndSet(false, true)) return false
        stopRequested.set(false)
        val sampleRate = 16000
        val minimum = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minimum <= 0) {
            capturing.set(false)
            onError("Unsupported audio configuration")
            return false
        }
        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC, sampleRate,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minimum * 2, 4096)
            )
        } catch (e: Exception) {
            capturing.set(false)
            onError(e.message ?: "Microphone initialization failed")
            return false
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            capturing.set(false)
            onError("Microphone initialization failed")
            return false
        }
        recorder = record
        worker = Thread({
            val output = File(context.cacheDir, "voice-capture-${System.nanoTime()}.pcm")
            var total = 0L
            var lastLevelUpdate = 0L
            var succeeded = false
            try {
                FileOutputStream(output).use { stream ->
                    record.startRecording()
                    val buffer = ByteArray(maxOf(minimum, 4096))
                    while (!stopRequested.get()) {
                        val count = record.read(buffer, 0, buffer.size, AudioRecord.READ_NON_BLOCKING)
                        if (count > 0) {
                            stream.write(buffer, 0, count)
                            total += count
                            val now = android.os.SystemClock.elapsedRealtime()
                            if (now - lastLevelUpdate >= 80L) {
                                lastLevelUpdate = now
                                var sum = 0.0
                                val samples = count / 2
                                for (i in 0 until samples) {
                                    val lo = buffer[2 * i].toInt() and 0xff
                                    val hi = buffer[2 * i + 1].toInt()
                                    val sample = ((hi shl 8) or lo).toShort().toInt() / 32768.0
                                    sum += sample * sample
                                }
                                val rms = if (samples > 0) kotlin.math.sqrt(sum / samples) else 0.0
                                val level = (rms * 6.0).coerceIn(0.0, 1.0).toFloat()
                                main.post { onLevel(level) }
                            }
                        } else if (count == 0) {
                            Thread.sleep(15)
                        } else if (count < 0) {
                            throw IllegalStateException("AudioRecord read failed: $count")
                        }
                    }
                }
                succeeded = true
            } catch (e: Exception) {
                output.delete()
                main.post { onError(e.message ?: "Audio capture failed") }
            } finally {
                capturing.set(false)
                try { record.stop() } catch (_: Exception) {}
                record.release()
                if (recorder === record) recorder = null
                worker = null
                if (output.exists() && !succeeded) {
                    output.delete()
                } else if (output.exists()) {
                    main.post { onComplete(output, total) }
                }
            }
        }, "IgnacioAudioCapture").also { it.start() }
        return true
    }

    fun stop() {
        stopRequested.set(true)
        // Do not release from the UI thread while read() is active.
        // The capture thread owns stop/release and final output.
    }

    fun isCapturing(): Boolean = capturing.get()
}
