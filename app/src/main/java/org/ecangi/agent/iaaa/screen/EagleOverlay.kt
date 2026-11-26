package org.ecangi.agent.iaaa.screen

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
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
        const val STOPPED_LABEL = "■ Eagle متوقف — اضغط للاستئناف"
        private const val RESULT_MS = 25_000L

        fun micLabel(state: Mic): String = when (state) {
            Mic.OFF -> "🎤 الميكروفون مطفأ"
            Mic.LISTENING -> "🎤 يستمع… قل «إيجل»"
            Mic.COLLECTING -> "🎤 قل «نفّذ» أو اضغط هنا"
            Mic.RUNNING -> "⏳ Eagle ينفّذ…"
        }

        /** The answer card stays short; the full answer belongs in the chat. */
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
    private lateinit var stopButton: Button
    private lateinit var micButton: Button
    private lateinit var result: TextView
    private var mic = Mic.OFF
    private var micWanted = true
    private var running: Job? = null
    private val recognizer = ContinuousRecognizer(context, ::heard) { code ->
        setMic(Mic.OFF); micWanted = false
        showResult("تعذّر تشغيل الميكروفون (رمز $code). اضغط زر الميكروفون للمحاولة مجدداً.")
    }
    private val stopListener: (Boolean) -> Unit = { stopped -> main.post { onStopChanged(stopped) } }

    fun show() {
        stopButton = button(STOP_LABEL, Color.rgb(198, 40, 40)) {
            if (ScreenPolicy.stopped.get()) ScreenPolicy.resume() else ScreenPolicy.stopAll()
        }
        micButton = button(micLabel(Mic.OFF), Color.rgb(55, 71, 79)) { onMicTapped() }
        result = TextView(context).apply {
            setBackgroundColor(Color.argb(235, 33, 33, 33)); setTextColor(Color.WHITE); setPadding(24, 16, 24, 16)
            maxWidth = context.resources.displayMetrics.widthPixels * 3 / 4; visibility = View.GONE
            setOnClickListener { visibility = View.GONE }
        }
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.END
            addView(stopButton); addView(micButton); addView(result)
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.END; y = 160 }
        runCatching { windows.addView(layout, params); panel = layout }
        ScreenPolicy.addStopListener(stopListener)
        onStopChanged(ScreenPolicy.stopped.get())
    }

    fun remove() {
        ScreenPolicy.removeStopListener(stopListener)
        recognizer.stop()
        scope.cancel()
        panel?.let { runCatching { windows.removeView(it) } }
        panel = null
    }

    private fun button(label: String, color: Int, onClick: () -> Unit) = Button(context).apply {
        text = label; isAllCaps = false; setBackgroundColor(color); setTextColor(Color.WHITE); setOnClickListener { onClick() }
    }

    private fun onStopChanged(stopped: Boolean) {
        if (panel == null) return
        stopButton.text = if (stopped) STOPPED_LABEL else STOP_LABEL
        stopButton.setBackgroundColor(if (stopped) Color.rgb(117, 117, 117) else Color.rgb(198, 40, 40))
        if (stopped) {
            running?.cancel()
            recognizer.stop(); wake.reset(); setMic(Mic.OFF)
        } else if (micWanted && mic == Mic.OFF) startListening()
    }

    private fun onMicTapped() {
        when (mic) {
            Mic.COLLECTING -> wake.finishNow()?.let(::execute) ?: setMic(Mic.LISTENING)
            Mic.LISTENING -> { micWanted = false; recognizer.stop(); wake.reset(); setMic(Mic.OFF) }
            Mic.OFF -> { micWanted = true; if (ScreenPolicy.stopped.get()) ScreenPolicy.resume() else startListening() }
            Mic.RUNNING -> Unit
        }
    }

    private fun startListening() {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            showResult("افتح Eagle واسمح له بالميكروفون، ثم اضغط زر الميكروفون هنا."); setMic(Mic.OFF); return
        }
        setMic(Mic.LISTENING)
        recognizer.start()
    }

    private fun heard(text: String) {
        if (mic == Mic.RUNNING) return
        val command = wake.hear(text)
        if (command != null) execute(command) else if (wake.collecting) setMic(Mic.COLLECTING)
    }

    private fun execute(command: String) {
        recognizer.stop()
        setMic(Mic.RUNNING)
        showResult("«$command»")
        running = scope.launch {
            val text = try {
                val memory = MemoryProvider.getOrInit { File(context.filesDir, "sovereign_memory.json") }
                val answer = withContext(Dispatchers.IO) { ChatTurn.run(context.applicationContext, memory, DenyAllAuthorizations(), command, emptyList()) }
                ChatTurn.reply(answer, AnswerSourceFlow(), { code -> "تعذّر الرد ($code)" }, question = command).message.content
            } catch (e: CancellationException) { "تم إيقاف Eagle." }
            catch (e: Exception) { ChatErrorText.forError(e, command) }
            showResult(shorten(text))
            running = null
            if (ScreenPolicy.stopped.get() || !micWanted) setMic(Mic.OFF) else startListening()
        }
    }

    private fun setMic(state: Mic) {
        mic = state
        if (panel != null) micButton.text = micLabel(state)
    }

    private fun showResult(text: String) {
        if (panel == null) return
        result.text = text
        result.visibility = View.VISIBLE
        main.removeCallbacksAndMessages(result)
        main.postAtTime({ result.visibility = View.GONE }, result, android.os.SystemClock.uptimeMillis() + RESULT_MS)
    }
}
