package org.ecangi.agent.iaaa.screen

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.cleanv2.ChatErrorText
import org.ecangi.agent.cleanv2.ChatTurn
import org.ecangi.agent.cleanv2.ContinuousRecognizer
import org.ecangi.agent.iaaa.DenyAllAuthorizations
import org.ecangi.agent.iaaa.MemoryProvider
import java.io.File
/**
 * The owner's controls over every app: the Stop button (stops everything and shows it; tap again to resume)
 * and the floating microphone (always listening, acts only on "إيجل … نفّذ"). A spoken command runs like a
 * chat message without history; anything needing approval is refused here, so it must be asked in the chat.
 */
class EagleOverlay(private val context: Context) {
    enum class Mic { OFF, LISTENING, COLLECTING, RUNNING }

    companion object {
        const val STOP_LABEL = "■ STOP Eagle"
        const val STOPPED_LABEL = "Eagle متوقف — اضغط مطولاً على ▶ أو اكتب له «فعّل الخدمة»"

        fun micLabel(state: Mic): String = when (state) {
            Mic.OFF -> "🎤 الميكروفون مطفأ"
            Mic.LISTENING -> "🎤 يستمع… قل «إيجل»"
            Mic.COLLECTING -> "🎤 أسمعك… قل الأمر"
            Mic.RUNNING -> "⏳ Eagle ينفّذ…"
        }

        /** The answer card stays short; the full answer is kept in the «أوامر إيجل الصوتية» chat. */
        fun shorten(answer: String, max: Int = 400): String {
            val plain = answer.replace(Regex("\\s*\\[\\d{1,2}]"), "").replace(Regex("[*#`]+"), "").trim()
            return if (plain.length <= max) plain else plain.take(max).trimEnd() + "…"
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val windows = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val wake = WakeCommand()
    private var panel: LinearLayout? = null
    private var card: TextView? = null
    private lateinit var stopButton: TextView
    private lateinit var micButton: TextView
    private var mic = Mic.OFF
    private var micWanted = true
    private var running: Job? = null
    private var pausedForDictation = false
    @Volatile private var alive = false
    private val recognizer = ContinuousRecognizer(context, ::heard, { code ->
        setMic(Mic.OFF); micWanted = false
        showResult(org.ecangi.agent.cleanv2.VoiceSettings.problem(code) ?: "تعذّر تشغيل الميكروفون (رمز $code). اضغط 🎤 للمحاولة مجدداً.")
        org.ecangi.agent.cleanv2.VoiceMetrics.add(context, org.ecangi.agent.cleanv2.VoiceMetrics.Kind.RECOGNITION_ERROR)
    }, onSpeaking = { on -> merge.speaking(on, System.currentTimeMillis()); if (on) main.removeCallbacks(settle) else armSettle() },
        onPartial = { p -> if (cutIn || merge.active || wake.collecting || wake.conversing()) showResult("🎤 $p") })   // on the phone or Google: his choice (VoiceSettings)
    private val merge = org.ecangi.agent.cleanv2.SpeechMerge()
    /** He finished talking (adaptive: SpeechMerge) → his request goes; still talking or hesitating → wait more. */
    private val settle: Runnable = object : Runnable { override fun run() {
        val now = System.currentTimeMillis(); val since = merge.stoppedSince
        when (val left = merge.remaining(now)) { null -> Unit
            0L -> merge.take(now)?.let { org.ecangi.agent.cleanv2.VoiceMetrics.add(context, org.ecangi.agent.cleanv2.VoiceMetrics.Kind.ENDPOINT_MS, now - since); dispatch(it) }
            else -> main.postDelayed(this, left) }
    } }
    private fun armSettle() { main.removeCallbacks(settle); merge.remaining(System.currentTimeMillis())?.let { main.postDelayed(settle, it) } }
    /** He cut in (while Eagle spoke or worked): stop talking at once and listen; his words stop or redirect the work. */
    private val bargeIn = org.ecangi.agent.cleanv2.BargeIn { onCutIn() }
    private var cutIn = false

    /** The chat's own dictation needs the microphone: the floating one steps aside, then comes back. */
    @Volatile private var dictating = false

    fun pauseForDictation(paused: Boolean): Boolean {
        dictating = paused
        if (paused) {
            bargeIn.stop(); main.removeCallbacks(settle); main.removeCallbacks(noise); merge.clear(); cutIn = false   // the chat's dictation takes the mic
            if (mic == Mic.LISTENING || mic == Mic.COLLECTING) { recognizer.stop(); wake.reset(); setMic(Mic.OFF); pausedForDictation = true; return true }
        } else if (pausedForDictation) {
            pausedForDictation = false
            if (micWanted && !ScreenPolicy.stopped.get() && mic == Mic.OFF) main.postDelayed({ if (mic == Mic.OFF && !dictating) startListening() }, 500)
        }
        return false
    }
    private val stopListener: (Boolean) -> Unit = { stopped -> main.post { onStopChanged(stopped) } }
    private val density = context.resources.displayMetrics.density; private fun dp(v: Int) = (v * density).toInt()
    fun ownAppInFront(front: Boolean) { panel?.visibility = if (front) View.GONE else View.VISIBLE }   // P6: Eagle shows its own

    /** Two small round buttons at the screen edge (drag to move), an answer card that never takes touches. */
    fun show() {
        alive = true
        if (voice == null) voice = runCatching { org.ecangi.agent.cleanv2.TtsManager(context.applicationContext) }.getOrNull()  // ready before the first answer
        // STOP acts the instant the finger touches it, never on release; a second tap cannot undo it.
        stopButton = circle("■") { if (ScreenPolicy.stopped.get()) showResult(STOPPED_LABEL) }
        micButton = circle("🎤") { onMicTapped() }
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(stopButton); addView(micButton, LinearLayout.LayoutParams(dp(44), dp(44)).apply { topMargin = dp(8) })
        }
        val params = overlayParams(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE).apply {
            gravity = Gravity.TOP or Gravity.END; x = dp(4); y = context.resources.displayMetrics.heightPixels * 55 / 100   // P6: below app bars
        }
        val move = { runCatching { windows.updateViewLayout(layout, params) }; Unit }
        stopButton.setOnTouchListener(DragToMove(params, move,
            onDown = { if (ScreenPolicy.stopped.get()) false else { ScreenPolicy.stopAll(byOwner = true); true } },
            onLongPress = { if (ScreenPolicy.stopped.get()) ScreenPolicy.resume(byOwner = true) }))
        micButton.setOnTouchListener(DragToMove(params, move))
        val answer = TextView(context).apply {
            background = GradientDrawable().apply { setColor(Color.argb(225, 33, 33, 33)); cornerRadius = dp(12).toFloat() }
            setTextColor(Color.WHITE); textSize = 13f; maxLines = 12; ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(12), dp(8), dp(12), dp(8)); maxWidth = context.resources.displayMetrics.widthPixels * 7 / 10
            visibility = View.GONE
        }
        val cardParams = overlayParams(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = dp(40) }
        runCatching { windows.addView(layout, params); panel = layout }
        runCatching { windows.addView(answer, cardParams); card = answer }
        ScreenPolicy.addStopListener(stopListener)
        onStopChanged(ScreenPolicy.stopped.get())
    }

    fun remove() {
        alive = false
        ScreenPolicy.removeStopListener(stopListener)
        main.removeCallbacks(settle); main.removeCallbacks(noise); speechEcho.cancel(); bargeIn.stop(); recognizer.stop()
        org.ecangi.agent.cleanv2.CallPath.end(context, voice); runCatching { voice?.shutdown() }; voice = null
        scope.cancel()
        panel?.let { runCatching { windows.removeView(it) } }
        card?.let { runCatching { windows.removeView(it) } }
        panel = null; card = null
    }

    private fun overlayParams(flags: Int) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT)

    private fun circle(label: String, onTap: () -> Unit) = TextView(context).apply {
        text = label; textSize = 18f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL }
        alpha = 0.85f; setOnClickListener { onTap() }
    }

    private fun paint(view: TextView, color: Int) { (view.background as? GradientDrawable)?.setColor(color) }

    private fun onStopChanged(stopped: Boolean) {
        if (panel == null) return
        stopButton.text = if (stopped) "▶" else "■"
        stopButton.contentDescription = if (stopped) STOPPED_LABEL else STOP_LABEL
        paint(stopButton, if (stopped) Color.rgb(117, 117, 117) else Color.rgb(198, 40, 40))
        if (stopped) {
            running?.cancel(); runCatching { voice?.stop() }; org.ecangi.agent.cleanv2.CallPath.end(context, voice); bargeIn.stop(); merge.clear(); cutIn = false; main.removeCallbacks(settle); main.removeCallbacks(noise)
            recognizer.stop(); wake.reset(); setMic(Mic.OFF)
            showResult(STOPPED_LABEL)
        } else if (micWanted && mic == Mic.OFF) startListening()
    }

    private fun onMicTapped() {
        when (mic) {
            Mic.COLLECTING -> (merge.take(0, force = true) ?: wake.finishNow())?.let(::dispatch) ?: setMic(Mic.LISTENING)
            Mic.LISTENING -> { micWanted = false; recognizer.stop(); wake.reset(); setMic(Mic.OFF) }
            Mic.OFF -> { micWanted = true; if (ScreenPolicy.stopped.get()) showResult(STOPPED_LABEL) else startListening() }
            Mic.RUNNING -> Unit
        }
    }

    private fun startListening(from: android.os.ParcelFileDescriptor? = null) {
        if (!alive || dictating) { from?.let { runCatching { it.close() } }; bargeIn.stop(); return }
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            showResult("افتح Eagle واسمح له بالميكروفون، ثم اضغط زر الميكروفون هنا."); setMic(Mic.OFF); return
        }
        setMic(Mic.LISTENING)
        recognizer.onSourceDone = { bargeIn.stop() }
        recognizer.start(from)
    }

    private var voice: org.ecangi.agent.cleanv2.TtsManager? = null
    private val speechEcho = org.ecangi.agent.cleanv2.SpeechEchoDelay(main)
    private fun speak(text: String, then: () -> Unit) {
        if (cutIn) return   // he is talking: the answer stays on the card, never read over him (nor heard as his words)
        val spoken = org.ecangi.agent.cleanv2.VoiceConversation.speakable(org.ecangi.agent.cleanv2.VoiceSettings.spoken(text, org.ecangi.agent.cleanv2.VoiceSettings.answer(context)))
        val tts = voice ?: runCatching { org.ecangi.agent.cleanv2.TtsManager(context.applicationContext) }.getOrNull()?.also { voice = it }
        if (spoken.isBlank() || tts == null || tts.outputMuted.value) { then(); return }
        recognizer.stop()   // the microphone never transcribes Eagle's own voice
        org.ecangi.agent.cleanv2.CallPath.begin(context, tts)   // the phone's echo canceller then knows Eagle's voice
        runCatching { tts.speak(spoken, onStart = {
            speechEcho.afterStart { if (alive && !cutIn && !tts.outputMuted.value) listenForCutIn(echo = true) }
        }) {
            speechEcho.cancel()
            main.post { if (!cutIn) bargeIn.stop(); org.ecangi.agent.cleanv2.CallPath.end(context, tts); if (!cutIn) then() } } }
            .onFailure { speechEcho.cancel(); bargeIn.stop(); org.ecangi.agent.cleanv2.CallPath.end(context, tts); then() }
    }

    private fun afterConversation() = main.postDelayed({
        if (alive && mic == Mic.COLLECTING && !wake.collecting && !wake.conversing()) setMic(Mic.LISTENING)
    }, WakeCommand.CONVERSE_MS + 500)

    private fun heard(text: String) {
        val now = System.currentTimeMillis()
        // A sentence cut by a pause is joined with what follows within a moment (SpeechMerge).
        val command = if (merge.active || cutIn) text else wake.hear(text)
        if (command != null) { merge.add(command, now); armSettle() }
        else setMic(if (wake.collecting || wake.conversing()) Mic.COLLECTING else Mic.LISTENING)
    }

    /** His request is complete: a cut-in "وقّف" stops the work; anything else replaces it (he corrected the course). */
    private fun dispatch(command: String) {
        val wasCut = cutIn; cutIn = false; main.removeCallbacks(noise)
        val meaning = org.ecangi.agent.cleanv2.BargeIn.meaning(command)
        if (wasCut) org.ecangi.agent.cleanv2.VoiceMetrics.add(context, if (meaning == org.ecangi.agent.cleanv2.BargeIn.Companion.Meaning.NOTHING) org.ecangi.agent.cleanv2.VoiceMetrics.Kind.NOISE_CUT_IN else org.ecangi.agent.cleanv2.VoiceMetrics.Kind.REAL_CUT_IN)
        if (wasCut && meaning == org.ecangi.agent.cleanv2.BargeIn.Companion.Meaning.NOTHING) { resumeAfterNoise(); return }
        if (wasCut && meaning == org.ecangi.agent.cleanv2.BargeIn.Companion.Meaning.STOP) {
            running?.cancel(); running = null; recognizer.stop(); showResult("تمام، وقّفت."); wake.openConversation(); startListening(); setMic(Mic.COLLECTING); return
        }
        running?.cancel(); running = null
        execute(command)
    }

    private fun onCutIn() {
        if (!alive || dictating || ScreenPolicy.stopped.get()) return
        cutIn = true; val heard = bargeIn.takeStream()   // cutIn first (the voice's completion keeps the hand-off); his voice from ~1 s before
        if (heard == null) bargeIn.stop()
        runCatching { voice?.stop() }; org.ecangi.agent.cleanv2.CallPath.end(context, voice)
        wake.openConversation(); showResult("🎤 تفضّل، أسمعك…")
        startListening(heard); setMic(Mic.COLLECTING)
        main.removeCallbacks(noise); main.postDelayed(noise, 8_000)
    }

    private val noise = Runnable { if (cutIn && !merge.active) { cutIn = false; org.ecangi.agent.cleanv2.VoiceMetrics.add(context, org.ecangi.agent.cleanv2.VoiceMetrics.Kind.NOISE_CUT_IN); resumeAfterNoise() } }
    private fun resumeAfterNoise() {
        if (running != null) { recognizer.stop(); setMic(Mic.RUNNING); listenForCutIn() } else { setMic(Mic.COLLECTING); afterConversation() }
    }

    private fun listenForCutIn(echo: Boolean = false) {
        if (alive && !dictating && !ScreenPolicy.stopped.get() && context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) bargeIn.start(echo, handOff = true)
    }

    private fun execute(command: String) {
        recognizer.stop()
        setMic(Mic.RUNNING)
        showResult("«$command»")
        listenForCutIn()   // he can say «وقّف» or correct the request while Eagle works
        running = scope.launch {
            val text = EnableService.reply(command, voice = true, channel = "overlay") ?: try {
                val memory = MemoryProvider.getOrInit { File(context.filesDir, "sovereign_memory.json") }
                val previous = withContext(Dispatchers.IO) { VoiceCommandLog.recent(context.applicationContext) }
                org.ecangi.agent.iaaa.cite.AssessmentTurns.owned { turn -> ChatTurn.reply(withContext(Dispatchers.IO) { ChatTurn.run(context.applicationContext, memory, DenyAllAuthorizations(), command, previous, turn) },
                    AnswerSourceFlow(), { code -> "تعذّر الرد ($code)" }, question = command).message.content }   // C5: verdicts owned run..reply
            } catch (e: CancellationException) { if (!alive) return@launch; "تم إيقاف Eagle." }
            catch (e: Exception) { ChatErrorText.forError(e, command) }
            withContext(Dispatchers.IO) { VoiceCommandLog.save(context.applicationContext, command, text) }
            showResult(shorten(text).let { if (it.length < text.trim().length) it + VoiceCommandLog.NOTE else it })
            running = null
            bargeIn.stop()
            // Eagle says the answer, then listens again with no name needed for a minute (the mic is off while it speaks).
            speak(text) { if (!alive) Unit else if (ScreenPolicy.stopped.get() || !micWanted) setMic(Mic.OFF) else { wake.openConversation(); startListening(); if (mic == Mic.LISTENING) { setMic(Mic.COLLECTING); afterConversation() } } }
        }
    }

    private fun setMic(state: Mic) {
        mic = state
        if (panel == null) return
        micButton.contentDescription = micLabel(state)
        micButton.text = if (state == Mic.RUNNING) "⏳" else "🎤"
        paint(micButton, when (state) {
            Mic.OFF -> Color.rgb(97, 97, 97)
            Mic.LISTENING -> Color.rgb(46, 125, 50)
            Mic.COLLECTING -> Color.rgb(239, 108, 0)
            Mic.RUNNING -> Color.rgb(21, 101, 192)
        })
        if (state == Mic.COLLECTING && !wake.conversing()) showResult(micLabel(state))  // the answer card stays readable
    }

    private fun showResult(text: String) {
        val view = card ?: return
        view.text = text
        view.visibility = View.VISIBLE
        main.removeCallbacksAndMessages(view)
        main.postAtTime({ view.visibility = View.GONE }, view, android.os.SystemClock.uptimeMillis() + VoiceCommandLog.showMillis(text))
    }
}
