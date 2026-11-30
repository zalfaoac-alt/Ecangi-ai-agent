package org.ecangi.agent.cleanv2

import android.Manifest
import android.content.Context
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import android.content.ContextWrapper
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

internal class ChatVoiceControls(
    val dictating: Boolean,
    val finishDictation: () -> Unit,
    val dictation: () -> Unit,
    val conversation: () -> Unit
)

/** Permission results only apply while the requesting chat is still foreground and unchanged. */
@Composable
internal fun rememberChatVoiceControls(
    chatId: String,
    busy: Boolean,
    talk: VoiceConversation,
    stop: StopController,
    append: (String) -> Unit,
    error: (String) -> Unit,
    send: (VoiceTurnState.Turn, String) -> Unit
): ChatVoiceControls {
    val compositionContext = LocalContext.current
    val context = compositionContext.applicationContext
    val activity = remember(compositionContext) {
        generateSequence(compositionContext) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<ComponentActivity>().firstOrNull()
    }
    val session = remember(context, stop) { VoiceInputSession(context, stop) }
    val latestSend by rememberUpdatedState(send)
    var dictating by remember { mutableStateOf(false) }
    var permission by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    fun finish() { session.stop(); dictating = false }
    fun start(conversation: Boolean) {
        if (busy || activity?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) == false) return
        if (conversation) {
            finish()
            stop.stopAll()
            if (!talk.start { turn, text -> latestSend(turn, text) }) error("المحادثة الصوتية مش متاحة هلّق. تأكّد إنّ خدمة إيجل مفعّلة.")
        } else {
            if (dictating) { finish(); return }
            session.start({ dictating = it }, append, { error(VoiceSettings.problem(it) ?: "تعذّر الإدخال الصوتي (رمز $it)") })
        }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val request = permission
        permission = null
        if (request?.first == chatId) {
            if (granted) start(request.second) else error("إذن الميكروفون مطلوب. فيك تسمح فيه من إعدادات الهاتف.")
        }
    }
    fun request(conversation: Boolean) {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) start(conversation)
        else if (permission == null) {
            permission = chatId to conversation
            launcher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    DisposableEffect(activity, session, talk) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                permission = null
                talk.end()
                finish()
            }
        }
        activity?.lifecycle?.addObserver(observer)
        onDispose {
            activity?.lifecycle?.removeObserver(observer)
            talk.end()
            finish()
        }
    }
    return ChatVoiceControls(dictating, ::finish, { request(false) }, { request(true) })
}

/** The experimental Live screen is a separate, debug-only entry point. */
@Composable
internal fun GeminiLiveEntry(context: Context, enabled: Boolean) {
    if (org.ecangi.agent.BuildConfig.DEBUG) {
        TextButton(
            enabled = enabled,
            onClick = {
                context.startActivity(android.content.Intent(context, org.ecangi.agent.voice.live.MainActivity::class.java)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        ) { Text("Gemini Live") }
    }
}
