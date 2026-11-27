package org.ecangi.agent.cleanv2

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Handler
import android.os.Looper
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Lets the owner cut in, like talking to a person: while Eagle speaks or works, the microphone keeps listening
 * through the phone's own echo cancelling (voice-call input), and the moment his voice rises clearly above what
 * the phone hears of itself, [onSpeech] fires once (stop talking, listen to him). Nothing is recorded or sent:
 * only the loudness of each 20 ms frame is looked at, on the phone.
 */
class BargeIn(private val onSpeech: () -> Unit) {
    /** Pure: decides from frame loudness (dB) whether someone started speaking. */
    class Vad(private val calibrationFrames: Int = 15, private val marginDb: Double = 12.0,
              private val minDb: Double = 45.0, private val window: Int = 15, private val needed: Int = 11) {
        private val calibration = mutableListOf<Double>()
        private val recent = ArrayDeque<Boolean>()
        var floor = 0.0; private set
        val threshold get() = maxOf(floor + marginDb, minDb)

        /** true = speech detected (fires once per start). */
        fun feed(db: Double): Boolean {
            if (calibration.size < calibrationFrames) {   // what the phone hears of itself (its own voice, the room)
                calibration += db
                if (calibration.size == calibrationFrames) floor = calibration.sorted()[calibrationFrames / 2]
                return false
            }
            val loud = db >= threshold
            recent.addLast(loud); if (recent.size > window) recent.removeFirst()
            if (!loud) floor = floor * 0.98 + db * 0.02     // follows slow changes of the background, never his voice
            return recent.size == window && recent.count { it } >= needed
        }
    }

    companion object {
        const val RATE = 16_000
        private const val FRAME = RATE / 50   // 20 ms

        /** Pure: loudness of one frame of 16-bit samples, in dB (0 for silence). */
        fun db(frame: ShortArray, size: Int = frame.size): Double {
            if (size <= 0) return 0.0
            var sum = 0.0
            for (i in 0 until size) { val s = frame[i].toDouble(); sum += s * s }
            val rms = sqrt(sum / size)
            return if (rms < 1) 0.0 else 20 * log10(rms)
        }

        enum class Meaning { STOP, NEW_REQUEST, NOTHING }
        private val STOP = Regex("(?i)^\\s*(?:(?:يا\\s+)?(?:إيجل|ايجل|eagle)[\\s،,]*)?(?:وق[ّ]?ف|وقفي|خلص|خلاص|بس|بكفي|إستنى|استنى|انتظر|اسكت|سكوت|stop|wait|enough|arr[eê]te|attends|stp|wa2ef|wa2if|khalas|khalass|bass)[\\s،,.!؟?]*$")
        /** Pure: what his words mean when he cuts in — stop, a new or corrected request, or nothing (noise). */
        fun meaning(text: String): Meaning {
            val t = text.trim()
            return when {
                t.isEmpty() || t.count { it.isLetter() } < 2 -> Meaning.NOTHING
                STOP.matches(t) -> Meaning.STOP
                else -> Meaning.NEW_REQUEST
            }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var running = false
    private var thread: Thread? = null

    @SuppressLint("MissingPermission")   // callers check RECORD_AUDIO first
    fun start() {
        if (running) return
        running = true
        thread = Thread({
            val size = maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), FRAME * 4)
            val rec = runCatching { AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, size) }.getOrNull()
            if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) { rec?.release(); running = false; return@Thread }
            val aec = if (AcousticEchoCanceler.isAvailable()) runCatching { AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true } }.getOrNull() else null
            val ns = if (NoiseSuppressor.isAvailable()) runCatching { NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true } }.getOrNull() else null
            val vad = Vad(); val frame = ShortArray(FRAME)
            try {
                rec.startRecording()
                while (running) {
                    val n = rec.read(frame, 0, FRAME)
                    if (n <= 0) continue
                    if (vad.feed(db(frame, n))) { running = false; main.post(onSpeech); break }
                }
            } catch (_: Exception) { running = false }
            finally { runCatching { rec.stop() }; rec.release(); aec?.release(); ns?.release() }
        }, "eagle-barge-in").also { it.start() }
    }

    /** Stops listening and gives the microphone back (waits briefly so the recognizer can take it at once). */
    fun stop() {
        running = false
        runCatching { thread?.join(300) }
        thread = null
    }
}
