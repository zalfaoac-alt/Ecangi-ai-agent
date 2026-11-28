package org.ecangi.agent.cleanv2

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Listens until the owner stops it: Android's recognizer ends after every pause, so each result is handed on
 * and listening starts again at once. Silence ("no match", "speech timeout") never ends the session; only
 * stop(), or a real failure (no permission, recognizer missing), does. Main thread only.
 */
class ContinuousRecognizer(
    private val context: Context,
    private val onText: (String) -> Unit,
    private val onFatal: (Int) -> Unit,
    /** Kept for callers; where speech is recognised is the owner's choice in VoiceSettings (never switched alone). */
    private val preferOffline: Boolean = false,
    /** true while he is speaking (start of speech, words arriving), false when he stops: endpointing follows him. */
    private val onSpeaking: (Boolean) -> Unit = {},
    /** Words recognised so far in the current sentence (shown live; kept if the recognizer fails before the end). */
    private val onPartial: (String) -> Unit = {},
    private val finalOnError: Boolean = true,
    private val preferredLanguage: String = VoiceSettings.language(context).recognitionTag,
    private val onReady: (String, Boolean) -> Unit = { _, _ -> }
) {
    companion object {
        private const val MAX_FAILURES = 8

        // These are integer service callbacks, including when a newer system recognizer is used on an older SDK.
        internal const val SERVER_DISCONNECTED = 11
        internal const val LANGUAGE_NOT_SUPPORTED = 12
        internal const val LANGUAGE_UNAVAILABLE = 13

        internal fun retryDelay(failures: Int) = 250L shl (failures - 1).coerceIn(0, 4)
        /** On-device recognition was chosen but this phone has none, or no Arabic installed: tell him, do not switch. */
        const val LOCAL_UNAVAILABLE = -100
        const val LOCAL_LANGUAGE_MISSING = -101

        /** Pauses and transient errors restart listening; anything else ends it. */
        fun shouldRestart(error: Int): Boolean = error in setOf(
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT, SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
            SpeechRecognizer.ERROR_CLIENT, SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SERVER_DISCONNECTED)

        /** Errors that a request without "on the phone only" may avoid (no offline language pack, server side). */
        fun fallsBack(error: Int): Boolean = error in setOf(SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_SERVER, LANGUAGE_NOT_SUPPORTED, LANGUAGE_UNAVAILABLE)

        /** 12 = language not supported, 13 = language unavailable: retry in the phone's own language. */
        fun isLanguage(error: Int): Boolean = error == LANGUAGE_NOT_SUPPORTED || error == LANGUAGE_UNAVAILABLE

        /** Pure: the language to try after the phone refused [current]. */
        fun nextLanguage(current: String?): String? = if (current == "ar-LB") "ar" else null

        /** Silence is not a failure; only real errors count towards giving up. */
        fun isSilence(error: Int): Boolean =
            error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT

        /** Each new piece of speech is added after what is already written, never replacing it. */
        fun append(current: String, chunk: String): String {
            val piece = chunk.trim()
            if (piece.isEmpty()) return current
            return if (current.isBlank()) piece else current.trimEnd() + " " + piece
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val beep = RecognizerBeep(context)
    private var engine: SpeechRecognizer? = null
    private var failures = 0
    private val local get() = locallyCaptured
    private var lastPartial = ""
    private var engineLocal: Boolean? = null
    /** Locale is fixed by the user for the lifetime of this recognizer. */
    private var language: String? = preferredLanguage
    private var attempt = 0L
    private var locallyCaptured = true
    var running = false
        private set

    /** Audio handed over by BargeIn (his cut-in, with the second before it); used for one sentence, then the mic. */
    private var source: android.os.ParcelFileDescriptor? = null
    /** Called when the handed-over audio is no longer read (BargeIn then gives the microphone back). */
    var onSourceDone: () -> Unit = {}
    private val sourceCheck = Runnable { if (source != null) { releaseSource(); restart(0, fresh = true) } }

    private fun releaseSource() {
        main.removeCallbacks(sourceCheck)
        val s = source ?: return
        source = null; runCatching { s.close() }; onSourceDone()
    }

    fun start(from: android.os.ParcelFileDescriptor? = null) {
        if (running) { from?.let { runCatching { it.close() } }; return }
        source = from
        if (from != null) main.postDelayed(sourceCheck, 1_500)   // the recognizer did not take the stream: back to the mic
        running = true
        locallyCaptured = VoiceSettings.recognition(context) == VoiceSettings.Recognition.LOCAL
        language = preferredLanguage
        failures = 0
        listen()
    }

    fun stop() {
        running = false
        attempt++
        lastPartial = ""
        main.removeCallbacksAndMessages(null)
        releaseSource()
        beep.restore()
        val old = engine
        engine = null
        runCatching { old?.cancel() }
        runCatching { old?.destroy() }
    }

    private fun intent() = VoiceHelper.createSpeechIntent().apply {
        removeExtra(RecognizerIntent.EXTRA_PROMPT)
        val tag = language
        if (tag != null) {  // Lebanese Arabic first; newer phones also switch to English or French when he does
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
            // Mixed Arabic/English/French — on the phone only the Arabic pack is asked for (a missing English pack
            // must not be reported as "Arabic missing").
            if (!local && android.os.Build.VERSION.SDK_INT >= 34) {
                putExtra("android.speech.extra.ENABLE_LANGUAGE_DETECTION", true)
                putExtra("android.speech.extra.LANGUAGE_DETECTION_ALLOWED_LANGUAGES", arrayListOf(tag, "en-US", "fr-FR"))
                putExtra("android.speech.extra.ENABLE_LANGUAGE_SWITCH", "balanced")
            }
        } else removeExtra(RecognizerIntent.EXTRA_LANGUAGE)
        if (local) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        val s = source
        if (s != null && android.os.Build.VERSION.SDK_INT >= 33) {   // raw 16 kHz mono PCM from BargeIn (goes where the recognizer goes)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, s)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, android.media.AudioFormat.ENCODING_PCM_16BIT)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16_000)
        } else removeExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE)
        // Wait for him: a sentence ends after ~3 s of silence, not at the first breath (phones that honour it).
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 3_000L)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2_500L)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 2_000L)
    }



    private fun listen() {
        if (!running) return
        // The owner switched on-the-phone ↔ Google: the engine is rebuilt at once (no more audio to the old one).
        if (engine != null && engineLocal != local) { val old = engine; engine = null; runCatching { old?.destroy() } }
        val current = engine ?: try {
            // On the phone: Android's on-device recognizer (guaranteed local). Its absence is reported, never replaced by the cloud.
            val made = if (local) LocalRecognition.create(context) ?: run { stop(); onFatal(LOCAL_UNAVAILABLE); return }
                else SpeechRecognizer.createSpeechRecognizer(context)
            made.also { engine = it; engineLocal = local }
        } catch (_: Exception) { stop(); onFatal(SpeechRecognizer.ERROR_CLIENT); return }
        beep.quiet()  // no "ding" on every restart
        try { current.setRecognitionListener(listener(++attempt)); current.startListening(intent()) } catch (_: Exception) { stop(); onFatal(SpeechRecognizer.ERROR_CLIENT) }
    }

    private fun restart(delayMs: Long, fresh: Boolean) {
        if (!running) return
        attempt++
        if (fresh) { val old = engine; engine = null; runCatching { old?.destroy() } }
        main.postDelayed({ listen() }, delayMs)
    }

    private fun listener(id: Long) = object : RecognitionListener {
        private fun live() = running && attempt == id
        override fun onReadyForSpeech(params: Bundle?) { if (live()) { main.removeCallbacks(sourceCheck); language?.let { onReady(it, local) } } }
        override fun onBeginningOfSpeech() { if (live()) onSpeaking(true) }
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() { if (live()) onSpeaking(false) }
        override fun onPartialResults(partialResults: Bundle?) {
            val p = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
            if (!live() || p.isEmpty() || lastPartial == p) return
            lastPartial = p; onSpeaking(true); onPartial(p)
        }
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
        override fun onResults(results: Bundle?) {
            if (!live()) return
            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() } ?: lastPartial.takeIf { finalOnError && it.isNotBlank() }
            lastPartial = ""
            if (text != null) {
                failures = 0
                onText(text)
            }
            if (!live()) return
            onSpeaking(false)   // a sentence ended, whatever the engine reported before
            val sourced = source != null; releaseSource()
            restart(150, fresh = sourced)
        }
        override fun onError(error: Int) {
            if (!live()) return
            // Words already heard are never lost because the recognizer failed before the end of the sentence.
            val partial = lastPartial
            lastPartial = ""
            if (finalOnError && partial.isNotBlank()) onText(partial)
            if (!live()) return
            onSpeaking(false)   // an error also ends "he is talking" (some engines never send end-of-speech)
            if (isLanguage(error) || error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                stop(); onFatal(error); return
            }
            if (source != null) { releaseSource(); restart(150, fresh = true); return }
            if (isSilence(error)) { restart(150, fresh = false); return }
            failures++
            val retry = if (local) VoiceRecovery.retryLocal(error, failures)
                else shouldRestart(error) && failures <= MAX_FAILURES
            if (retry) {
                if (failures >= 2) VoiceDiagnostics.report(context, VoiceDiagnostics.Event.RETRIES, error)
                restart(retryDelay(failures), fresh = true)
            } else {
                stop(); onFatal(error)
            }
        }
    }
}
