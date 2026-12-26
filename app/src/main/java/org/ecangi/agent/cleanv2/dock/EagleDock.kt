package org.ecangi.agent.cleanv2.dock

import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.AppLanguage
import org.ecangi.agent.cleanv2.ChatErrorText
import org.ecangi.agent.cleanv2.ChatTurn
import org.ecangi.agent.cleanv2.PendingToolApproval
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.cleanv2.forgetPreview
import org.ecangi.agent.cleanv2.voice.VoiceInput
import org.ecangi.agent.cleanv2.voice.VoiceText
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.MemoryProvider
import org.ecangi.agent.iaaa.cite.AssessmentTurns
import org.ecangi.agent.iaaa.live.LiveExecutionJournal
import org.ecangi.agent.iaaa.screen.ScreenPolicy

/**
 * The owner's bottom panel (his design, Dec 22 2026): a small Eagle box over whatever app is open, so he can keep
 * talking to Eagle without leaving that app. It runs the same chat pipeline as the main screen. Anything that needs
 * the full confirmation screen (mail, connector actions) is declined here and asked for inside the Eagle app.
 */
class EagleDock(private val context: Context) {
    private val windows = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val lang get() = AppLanguage.current(context)
    private val memory = MemoryProvider.getOrInit { File(context.filesDir, "sovereign_memory.json") }
    private val approvals = SessionToolApproval({ null }) { args -> forgetPreview(memory, args) }
    private val history = mutableListOf<ChatMessage>()
    private var job: Job? = null
    private var collector: Job? = null
    private val voice = VoiceInput(context)
    private var views: DockViews? = null
    private var params: WindowManager.LayoutParams? = null

    val isShown: Boolean get() = views != null

    fun show() {
        if (views != null) return
        val actions = DockActions(
            { send() }, { stopNow() }, { hide() }, { decide(it) }, { allowTyping(true) }
        ) { dictate() }
        val built = buildDockViews(context, lang, actions)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        if (runCatching { windows.addView(built.root, lp) }.isSuccess) { views = built; params = lp }
        collector = scope.launch { approvals.pending.collect { request -> onApproval(request) } }
    }

    fun hide() {
        voice.stop()
        job?.cancel(); job = null
        collector?.cancel(); collector = null
        views?.let { runCatching { windows.removeView(it.root) } }
        views = null; params = null
    }

    private fun allowTyping(on: Boolean) {
        val lp = params ?: return
        val view = views?.root ?: return
        val flag = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        lp.flags = if (on) lp.flags and flag.inv() else lp.flags or flag
        runCatching { windows.updateViewLayout(view, lp) }
    }

    private fun showAnswer(text: String) {
        val v = views ?: return
        v.answer.text = text
        (v.answer.parent as? View)?.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
    }

    private val working: (Boolean) -> Unit = { on ->
        views?.let {
            it.status.text = EagleDockText.text(EagleDockText.Key.WORKING, lang)
            it.status.visibility = if (on) View.VISIBLE else View.GONE
        }
    }

    private fun onApproval(request: PendingToolApproval?) {
        val v = views ?: return
        when {
            request == null -> v.approvalBox.visibility = View.GONE
            request.connector != null -> {
                approvals.decide(request.id, false)
                showAnswer(EagleDockText.text(EagleDockText.Key.FULL_SCREEN, lang))
            }
            else -> {
                v.approvalText.text = EagleDockText.approvalLine(request, lang)
                v.approvalBox.visibility = View.VISIBLE
            }
        }
    }

    private fun dictate() {
        val v = views ?: return
        val micOk = context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        when {
            voice.listening -> { voice.stop(); working(false) }
            !micOk -> showAnswer(VoiceText.text(VoiceText.Key.NO_PERMISSION, lang))
            else -> {
                val before = v.input.text.toString()
                allowTyping(false)
                voice.start(lang,
                    onHeard = { heard, _ -> v.input.setText(VoiceText.mergeDictation(before, heard)) },
                    onFailure = { showAnswer(VoiceText.text(it, lang)) },
                    onEnd = { })
            }
        }
    }

    private fun decide(approved: Boolean) {
        approvals.pending.value?.let { approvals.decide(it.id, approved) }
        views?.approvalBox?.visibility = View.GONE
    }

    private fun stopNow() {
        ScreenPolicy.stopAll(byOwner = false)
        job?.cancel()
        working(false)
        showAnswer(EagleDockText.text(EagleDockText.Key.STOPPED, lang))
        ScreenPolicy.resume(byOwner = false)
    }

    private fun send() {
        val v = views ?: return
        val prompt = v.input.text.toString().trim()
        if (prompt.isBlank() || job?.isActive == true) return
        v.input.setText("")
        allowTyping(false)
        showAnswer("")
        working(true)
        val previous = history.toList()
        history += ChatMessage("user", prompt)
        job = scope.launch {
            val outcome = runCatching { answerFor(prompt, previous) }
            val failure = outcome.exceptionOrNull()
            when {
                failure == null -> outcome.getOrNull()?.let { reply ->
                    history += reply
                    showAnswer(EagleDockText.plain(reply.content))
                }
                failure is CancellationException -> showAnswer(EagleDockText.text(EagleDockText.Key.STOPPED, lang))
                else -> showAnswer(ChatErrorText.forError(failure, prompt))
            }
            working(false)
            views?.approvalBox?.visibility = View.GONE
        }
    }

    private suspend fun answerFor(prompt: String, previous: List<ChatMessage>): ChatMessage {
        val journal = LiveExecutionJournal(UUID.randomUUID().toString())
        val failed = { code: String -> context.getString(R.string.answer_failed, code) }
        return AssessmentTurns.owned { turn ->
            val response = withContext(Dispatchers.IO + journal + org.ecangi.agent.iaaa.deepmemory.ChatProject("")) {
                ChatTurn.run(context, memory, approvals, prompt, previous, turn)
            }
            withContext(Dispatchers.Default) {
                ChatTurn.reply(response, AnswerSourceFlow(), failed, question = prompt)
            }
        }.message
    }
}
