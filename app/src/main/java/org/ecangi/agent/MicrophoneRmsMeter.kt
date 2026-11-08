package org.ecangi.agent

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.sqrt

/** Independent microphone meter; falls back to SpeechRecognizer RMS if concurrent capture is unavailable. */
class MicrophoneRmsMeter(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val level = MutableStateFlow(0f)
    val volume: StateFlow<Float> = level
    private var job: Job? = null
    private var recorder: AudioRecord? = null

    fun start() {
        if (job?.isActive == true) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        job = scope.launch {
            val sampleRate = 16000
            val min = AudioRecord.getMinBufferSize(sampleRate,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) return@launch
            val bufferSize = maxOf(min * 2, 4096)
            try {
                val audio = AudioRecord(MediaRecorder.AudioSource.MIC, sampleRate,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufferSize)
                if (audio.state != AudioRecord.STATE_INITIALIZED) {
                    audio.release()
                    return@launch
                }
                recorder = audio
                audio.startRecording()
                val samples = ShortArray(1024)
                while (isActive) {
                    val count = audio.read(samples, 0, samples.size)
                    if (count > 0) {
                        var sum = 0.0
                        for (i in 0 until count) {
                            val x = samples[i].toDouble() / Short.MAX_VALUE
                            sum += x * x
                        }
                        val rms = sqrt(sum / count).toFloat()
                        level.value = (rms * 12f).coerceIn(0f, 1f)
                    } else if (count < 0) break
                }
            } catch (e: Exception) {
                Log.e("VOICE_DEBUG", "AudioRecord meter unavailable", e)
            } finally {
                try { recorder?.stop() } catch (_: Exception) {}
                recorder?.release()
                recorder = null
                level.value = 0f
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        try { recorder?.stop() } catch (_: Exception) {}
        recorder?.release()
        recorder = null
        level.value = 0f
    }
}
