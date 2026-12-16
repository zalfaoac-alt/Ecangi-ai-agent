package org.ecangi.agent.cleanv2.live

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.TtsManager
import org.ecangi.agent.cleanv2.FloatingMicOwnership
import org.ecangi.agent.cleanv2.StopController
import org.ecangi.agent.cleanv2.VoiceOutputMute
import org.ecangi.agent.cleanv2.VoiceSettings
import org.ecangi.agent.cleanv2.VoiceSpeed
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.spend.SpendMeter

/** Main-thread owner of an opted-in, foreground-only audio session. */
internal class LiveVoiceController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val stopController: StopController
) {
    var choosing by mutableStateOf(false)
    var pendingVoice: LiveVoice? = null
    var permissionPending = false
    var answeredBy by mutableStateOf<LiveEngine?>(null)
        private set
    var active by mutableStateOf(false)
        private set
    private val mute = VoiceOutputMute.forApp(context)
    private val micOwner = Any()
    private var job: Job? = null
    internal val resultBinding = LiveVoiceResultBinding()
    internal var foreground = false
    private var cancelReadout: (() -> Unit)? = null

    fun stop() {
        resultBinding.invalidate()
        stopInput()
    }

    fun stopInput() {
        endReadout()
        choosing = false
        pendingVoice = null
        permissionPending = false
        job?.cancel()
    }

    private fun endReadout() {
        val stop = cancelReadout
        cancelReadout = null
        stopController.remove("gemini-live-readout")
        stop?.invoke()
    }

    fun readReviewedResult(
        ticket: LiveVoiceResultBinding.Ticket, session: String,
        status: LiveVoiceResultStatus, tts: TtsManager, failed: () -> Unit
    ) {
        if (!resultBinding.take(ticket, session, foreground, ScreenPolicy.stopped.get())) return
        endReadout()
        val text = context.getString(when (status) {
            LiveVoiceResultStatus.NO_RECEIPT -> R.string.gemini_live_result_no_receipt
            LiveVoiceResultStatus.UNCONFIRMED -> R.string.gemini_live_result_unconfirmed
            LiveVoiceResultStatus.INCOMPLETE -> R.string.gemini_live_result_incomplete
            LiveVoiceResultStatus.VERIFIED -> R.string.gemini_live_result_verified
        })
        val cancel: () -> Unit = { tts.stop() }
        cancelReadout = cancel
        stopController.register("gemini-live-readout", ::endReadout)
        tts.speak(text, { if (cancelReadout === cancel) platformAnswered() }, offlineOnly = true) { error ->
            if (cancelReadout === cancel) {
                cancelReadout = null
                stopController.remove("gemini-live-readout")
                if (error) failed()
            }
        }
    }

    fun start(voice: LiveVoice, privateChat: Boolean, onEnd: (LiveVoiceSession.End) -> Unit) {
        if (job != null || ScreenPolicy.stopped.get()) return
        resultBinding.invalidate()
        endReadout()
        answeredBy = null
        active = true
        val work = scope.launch(start = CoroutineStart.LAZY) {
            var result: LiveVoiceSession.End? = null
            val audit = LiveVoiceAudit(context.noBackupFilesDir.resolve("turn-trace").takeUnless { privateChat }, SystemClock::elapsedRealtime)
            val stopOnMute = mute.registerStop(::stop)
            val wait = FloatingMicOwnership.hold(micOwner)
            try {
                audit.begin()
                result = ScreenPolicy.stoppable {
                    if (wait > 0) delay(wait)
                    val spend = SpendMeter.Store(context)
                    val budget = withContext(Dispatchers.IO) {
                        val status = spend.status("gemini")
                        blocksGemini(status)
                    }
                    if (budget) return@stoppable LiveVoiceSession.End.Fallback(LiveError.QUOTA)
                    val credential = withContext(Dispatchers.IO) {
                        try { GroqKeyStore(context, "gemini").readSecureOnly() } catch (_: Exception) { "" }
                    }
                    if (credential.isBlank()) return@stoppable LiveVoiceSession.End.Fallback(LiveError.AUTH)
                    val cutIn = VoiceSettings.cutIn(context)
                    LiveVoiceSession({ LiveVoiceSocket.connect(credential) },
                        LiveAndroidMedia({ VoiceSpeed.rate(context) }, { cutIn }), SystemClock::elapsedRealtime,
                        { mute.muted.value }, { answeredBy = it }, audit::attempt).run(voice)
                }
            } finally {
                stopOnMute()
                FloatingMicOwnership.release(micOwner)
                stopController.remove("gemini-live")
                active = false
                try { audit.finish(when (val end = result) {
                    null -> LiveError.STOPPED
                    LiveVoiceSession.End.Idle -> LiveError.IDLE
                    LiveVoiceSession.End.OwnerWordsUnavailable -> LiveError.OWNER_WORDS_UNAVAILABLE
                    is LiveVoiceSession.End.Fallback -> end.reason
                    is LiveVoiceSession.End.Draft -> null
                }) } finally { job = null }
            }
            currentCoroutineContext().ensureActive()
            if (!ScreenPolicy.stopped.get()) result?.let(onEnd)
        }
        job = work
        stopController.register("gemini-live", ::stop)
        work.start()
    }

    companion object {
        fun blocksGemini(status: SpendMeter.Status) = status.reached || status.budget != null && status.unknownMonth
    }

    fun platformAnswered() { answeredBy = LiveEngine.ANDROID_TTS }
}
