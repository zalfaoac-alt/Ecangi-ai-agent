package org.ecangi.agent.cleanv2.voice

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import org.ecangi.agent.iaaa.governance.StrictLocal
import org.ecangi.agent.iaaa.screen.ScreenPolicy

/** The message box a dictation writes in; [dictated] remembers which of its words were spoken. */
internal class VoiceTarget(
    val current: () -> String, val dictated: DictatedWords = DictatedWords(),
    /** A whole sentence was heard, by itself: for a question that is answered by voice. */
    val finished: (String) -> Unit = {},
    /** The microphone is closed, by whoever closed it. */
    val ended: () -> Unit = {}, val write: (String) -> Unit
)

/**
 * Tap-to-talk dictation with Android's own recognizer. The microphone opens only from his tap, only one at a time in
 * all of Eagle, and closes when he taps again, leaves the screen, turns the screen off or presses Stop (VOI-18). No
 * audio is kept, and none reaches Eagle. Main thread only.
 */
class VoiceInput(private val context: Context) {
    private var session: DictationSession? = null
    private var release: () -> Unit = {}
    private var overReading = false

    val available: Boolean get() = PhoneRecognizer.exists(context)
    val listening: Boolean get() = session?.active == true

    /**
     * [lang] is the language of the notices; the dictation language is his own choice. False when it may not open.
     * He speaks now, and Eagle's own voice must not be written as his words, so a reading ends, unless the caller
     * tells the two apart and wants to hear him [whileReading].
     */
    internal fun start(lang: String, box: VoiceTarget, whileReading: Boolean = false): Boolean {
        holder?.cancel()
        if (!whileReading) VoiceOutput.stop()
        overReading = whileReading
        val refusal = VoiceGate.refusal(gate())
        if (refusal != null) { VoiceControls.fail(refusal, lang); return false }
        val text = DictationText(box.current())
        box.dictated.begin(box.current())
        val tag = SpeechLanguages.pick(VoiceText.recognitionTag(VoiceSettings.language(context)), SpeechLanguages.known)
        val created = DictationSession(DictationPlan.attempts(tag, StrictLocal.on(), lastWay),
            { way -> PhoneRecognizer(context, way.onPhoneOnly) }, clock(),
            Screen(lang, box, text))
        holder = this
        session = created
        release = hold()
        created.start()
        return true
    }

    /** His second tap: the microphone closes now and the last words are still written. */
    fun stop() { session?.stop() }

    /** Closed at once; nothing more is written. */
    fun cancel() { session?.cancel() }

    private inner class Screen(val lang: String, val box: VoiceTarget, val text: DictationText) : DictationOut {
        override fun phase(phase: MicPhase) = VoiceControls.show(phase, lang)
        override fun level(db: Float) = VoiceControls.heardLevel(SoundMeter.bar(db))
        override fun worked(attempt: Attempt) { lastWay = attempt }

        override fun newSentence() = text.settle()

        override fun words(text: String, final: Boolean) {
            box.dictated.heard(text)  // before the box shows them, so no draft can be written without this knowledge
            box.write(this.text.next(box.current(), text, final))
            if (final && text.isNotBlank()) box.finished(text)
        }

        override fun ended(problem: VoiceText.Key?) {
            release(); release = {}
            session = null
            if (holder === this@VoiceInput) holder = null
            if (problem != null) VoiceControls.fail(problem, lang)
            box.ended()
        }
    }

    private fun gate() = VoiceGate.State(
        permitted = permitted(context), recognizer = available, strictLocal = StrictLocal.on(),
        onPhone = PhoneRecognizer.existsOnPhone(context), inCall = VoiceSound.inCall(context)
    )

    private fun clock(): VoiceClock {
        val main = Handler(Looper.getMainLooper())
        return VoiceClock(SystemClock::elapsedRealtime) { wait, work -> main.postDelayed(work, wait) }
    }

    /** Pauses music while he speaks, and closes the microphone with the screen or with Eagle's Stop. */
    private fun hold(): () -> Unit {
        val main = Handler(Looper.getMainLooper())
        val screenOff = object : BroadcastReceiver() {
            override fun onReceive(receiver: Context?, intent: Intent?) = cancel()
        }
        ContextCompat.registerReceiver(context, screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        val stopped: (Boolean) -> Unit = { stop -> if (stop) main.post { cancel() } }
        ScreenPolicy.addStopListener(stopped)
        // The recognizer may ask for the sound itself, so losing it is no reason to stop listening.
        val quiet = if (overReading) null else VoiceSound.take(context,
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE) {}
        return {
            runCatching { context.unregisterReceiver(screenOff) }
            ScreenPolicy.removeStopListener(stopped)
            quiet?.invoke()
        }
    }

    companion object {
        /** The one dictation that has the microphone now, in the chat or in the bottom panel. */
        private var holder: VoiceInput? = null
        /** The way that worked last; tests forget it, so that one does not decide how the next one starts. */
        @androidx.annotation.VisibleForTesting internal var lastWay: Attempt? = null

        /** The microphone is open beside a reading, whose sound the phone's recognizer may ask for. */
        internal val besideReading: Boolean get() = holder?.overReading == true

        /** Closes the microphone wherever it is open: a sent message is never followed by late words. */
        fun closeAll() { holder?.cancel() }

        fun permitted(context: Context): Boolean = ContextCompat.checkSelfPermission(
            context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        /** The message the owner needs for a recognizer error code; null when nothing should be said (he cancelled). */
        fun errorKey(code: Int): VoiceText.Key? = when (code) {
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> VoiceText.Key.NO_PERMISSION
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> VoiceText.Key.NOTHING_HEARD
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
            SpeechRecognizer.ERROR_SERVER -> VoiceText.Key.NETWORK
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY, DictationPlan.TOO_MANY_REQUESTS -> VoiceText.Key.BUSY
            DictationPlan.LANGUAGE_NOT_SUPPORTED, DictationPlan.LANGUAGE_UNAVAILABLE -> VoiceText.Key.NO_LANGUAGE
            SpeechRecognizer.ERROR_CLIENT -> null
            else -> VoiceText.Key.TRY_AGAIN
        }
    }
}
