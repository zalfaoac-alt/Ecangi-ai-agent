package org.ecangi.agent.cleanv2

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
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
              private val minDb: Double = 45.0, private val window: Int = 15, private val needed: Int = 11,
              /** 0.5 = median (a quiet room); 0.9 while Eagle speaks: the floor is the loud end of its own echo. */
              private val percentile: Double = 0.5) {
        private val calibration = mutableListOf<Double>()
        private val recent = ArrayDeque<Boolean>()
        var floor = 0.0; private set
        val threshold get() = maxOf(floor + marginDb, minDb)

        /** true = speech detected (fires once per start). [voice] = the frame sounds like a human voice (WebRTC VAD). */
        fun feed(db: Double, voice: Boolean = true): Boolean {
            if (calibration.size < calibrationFrames) {   // what the phone hears of itself (its own voice, the room)
                calibration += db
                if (calibration.size == calibrationFrames) floor = calibration.sorted()[((calibrationFrames - 1) * percentile).toInt()]
                return false
            }
            val loud = db >= threshold && voice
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
    /** Each start is its own session: a late thread from an earlier one can never come back to life. */
    private val session = java.util.concurrent.atomic.AtomicInteger()
    @Volatile private var callbackSession = 0
    private val streamLock = Any()
    private val running get() = session.get() != 0
    private var thread: Thread? = null
    @Volatile internal var finishingInterruption = false
        private set
    /** After a cut-in (Android 13+): the recognizer reads his voice from here, starting ~1 s before he was noticed. */
    @Volatile private var stream: ParcelFileDescriptor? = null

    /** The recognizer's end of the hand-off (null = the recognizer opens the microphone itself, as before). */
    fun takeStream(): ParcelFileDescriptor? = synchronized(streamLock) { stream.also { stream = null } }

    /**
     * [echo] = Eagle is speaking: calibrate on its own voice (half a second, loud end) and ask for a clearer rise.
     * Without the phone's echo canceller, cutting in over the voice is not attempted (it would hear itself).
     * [handOff] = after his voice is noticed, keep the microphone and pass the audio (with the second before it) to
     * the recognizer, so a short «وقّف» is never cut. The audio stays in memory on the phone and is never stored.
     */
    fun start(echo: Boolean = false, handOff: Boolean = false) = capture(echo, handOff)

    internal fun startRecorded(onEvent: (InterruptCapture.Event) -> Unit, onMicError: () -> Unit) =
        capture(echo = true, handOff = false, onEvent = onEvent, onMicError = onMicError)

    @SuppressLint("MissingPermission")   // callers check RECORD_AUDIO first
    private fun capture(echo: Boolean, handOff: Boolean, onEvent: ((InterruptCapture.Event) -> Unit)? = null,
                        onMicError: () -> Unit = {}) {
        if (running || thread?.isAlive == true) return
        if (echo && !AcousticEchoCanceler.isAvailable()) return
        val mine = (System.nanoTime().toInt() or 1).also { session.set(it); callbackSession = it }
        fun live() = session.get() == mine
        fun post(action: () -> Unit) = main.post { if (callbackSession == mine) action() }
        fun postSpeech() = post(onSpeech)
        thread = Thread({
            val size = maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), FRAME * 4)
            val rec = runCatching { AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, size) }.getOrNull()
            if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
                rec?.release(); session.compareAndSet(mine, 0); post(onMicError); return@Thread
            }
            val aec = if (AcousticEchoCanceler.isAvailable()) runCatching { AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true } }.getOrNull() else null
            if (echo && aec?.enabled != true) {
                aec?.release()
                rec.release()
                session.compareAndSet(mine, 0)
                post(onMicError)
                return@Thread
            }
            val ns = if (NoiseSuppressor.isAvailable()) runCatching { NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true } }.getOrNull() else null
            val recorded = onEvent?.let { InterruptCapture() }
            val vad = if (recorded != null) Vad(calibrationFrames = 6, marginDb = 15.0, window = 8, needed = 5, percentile = 0.9)
                else if (echo) Vad(calibrationFrames = 25, marginDb = 15.0, percentile = 0.9) else Vad()
            val speech = SpeechDetector.open()   // WebRTC VAD: a human voice, not a bang, music or a fan
            val ring = PreRoll(50); val frame = ShortArray(FRAME)
            var out: java.io.OutputStream? = null; var until = 0L; var dropped = 0
            var detectedWithoutPipe = false
            var outcome: InterruptCapture.Event? = null
            var microphoneError = false
            try {
                rec.startRecording()
                while (live()) {
                    val n = rec.read(frame, 0, FRAME)
                    if (n < 0) { microphoneError = true; break }
                    if (n == 0) continue
                    if (out != null) {          // handing his voice to the recognizer, up to 15 s or until stop()
                        if (System.currentTimeMillis() > until) break
                        // Never blocks: if the recognizer is not reading (it opened its own mic), frames are dropped and
                        // after 2 s the microphone is given back.
                        try { out.write(PreRoll.bytes(frame, n)); dropped = 0 } catch (_: java.io.IOException) { if (++dropped > 100) break }
                        continue
                    }
                    frame.fill(0, n)
                    val voiced = speech?.isSpeech(frame) ?: !echo
                    val trigger = vad.feed(db(frame, n), voiced)
                    if (recorded != null) {
                        when (val event = recorded.frame(frame, n, voiced, trigger)) {
                            InterruptCapture.Event.Started -> {
                                val current = synchronized(streamLock) {
                                    live().also { if (it) finishingInterruption = true }
                                }
                                if (!current) break
                                post { onEvent(event) }
                            }
                            null -> Unit
                            else -> { outcome = event; break }
                        }
                        continue
                    }
                    ring.add(frame, n)
                    if (trigger) {
                        if (!live()) break
                        val pipe = if (handOff && Build.VERSION.SDK_INT >= 33) runCatching { ParcelFileDescriptor.createPipe() }.getOrNull() else null
                        if (pipe == null) { detectedWithoutPipe = true; break }
                        if (Build.VERSION.SDK_INT >= 30) runCatching { android.system.Os.fcntlInt(pipe[1].fileDescriptor, android.system.OsConstants.F_SETFL, android.system.OsConstants.O_NONBLOCK) }
                        val accepted = synchronized(streamLock) {
                            if (live()) { stream = pipe[0]; true } else false
                        }
                        if (!accepted) { pipe.forEach { runCatching { it.close() } }; break }
                        out = ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])
                        runCatching { out.write(ring.drain()) }; until = System.currentTimeMillis() + 15_000
                        postSpeech()
                    }
                }
            } catch (_: Exception) {
                microphoneError = true
            } finally {
                runCatching { out?.close() }; runCatching { rec.stop() }; runCatching { rec.release() }; runCatching { aec?.release() }; runCatching { ns?.release() }
                runCatching { speech?.close() }; ring.clear(); recorded?.clear()
            }
            if (session.compareAndSet(mine, 0)) {
                when {
                    microphoneError -> post(onMicError)
                    outcome != null && onEvent != null -> main.post {
                        if (callbackSession == mine) onEvent(checkNotNull(outcome))
                        else (outcome as? InterruptCapture.Event.Complete)?.pcm?.fill(0)
                    }
                    detectedWithoutPipe -> postSpeech()
                }
            } else (outcome as? InterruptCapture.Event.Complete)?.pcm?.fill(0)
        }, "eagle-barge-in").also { it.start() }
    }

    /** Cancel callbacks immediately. Wait for native audio release away from the main thread. */
    fun stop(onReleased: (() -> Unit)? = null) {
        synchronized(streamLock) {
            session.set(0)
            callbackSession = 0
            finishingInterruption = false
            stream?.let { runCatching { it.close() } }
            stream = null
        }
        val worker = thread
        if (worker == null || !worker.isAlive) {
            thread = null
            onReleased?.invoke()
        } else if (onReleased != null) {
            Thread({
                worker.join()
                main.post {
                    if (thread === worker) thread = null
                    onReleased()
                }
            }, "eagle-barge-release").start()
        }
    }
}
