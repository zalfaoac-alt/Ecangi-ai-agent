package org.ecangi.agent.cleanv2.live

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.TtsManager
import org.ecangi.agent.cleanv2.VoiceConversation
import org.ecangi.agent.cleanv2.VoiceInputSession
import org.ecangi.agent.iaaa.screen.ScreenPolicy

internal fun canReviewLiveDraft(busy: Boolean, text: String, attachment: String?, approving: Boolean) =
    !busy && text.isBlank() && attachment == null && !approving

@Composable
internal fun BindLiveToForeground(live: LiveVoiceController) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, live) {
        live.foreground = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) live.foreground = true
            if (event == Lifecycle.Event.ON_STOP) {
                live.foreground = false
                live.stop()
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            live.foreground = false
            live.stop()
        }
    }
}

internal fun startOwnerVoice(
    voice: LiveVoice?, live: LiveVoiceController, talk: VoiceConversation, input: VoiceInputSession,
    tts: TtsManager, resetIndicators: () -> Unit, listen: () -> Unit,
    draft: (EagleLiveBridge.Draft) -> Unit, notice: (String) -> Unit, context: Context, privateChat: Boolean
) {
    if (voice == null) {
        talk.start(listen)
        return
    }
    if (ScreenPolicy.stopped.get()) return
    talk.end()
    input.stop()
    tts.stop()
    resetIndicators()
    live.start(voice, privateChat) { result ->
        when (result) {
            LiveVoiceSession.End.Idle -> notice(context.getString(R.string.gemini_live_idle))
            LiveVoiceSession.End.OwnerWordsUnavailable -> notice(context.getString(R.string.gemini_live_words_unavailable))
            is LiveVoiceSession.End.Draft -> draft(result.request)
            is LiveVoiceSession.End.Fallback -> {
                notice(context.getString(R.string.gemini_live_fallback, result.reason.name))
                talk.start(listen, onVoiceStarted = live::platformAnswered, offlineOnly = true)
            }
        }
    }
}
