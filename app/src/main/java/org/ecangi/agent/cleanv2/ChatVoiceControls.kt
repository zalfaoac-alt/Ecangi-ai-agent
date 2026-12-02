package org.ecangi.agent.cleanv2

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.graphics.Color
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import androidx.compose.ui.unit.dp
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

/** The single voice-conversation entry; the mic still performs dictation. */
internal fun openGeminiLive(context: Context) {
    context.startActivity(android.content.Intent(context, org.ecangi.agent.voice.live.MainActivity::class.java)
        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
        .putExtra("eagle_live_start", true))
}

/** Pending voice approvals remain reachable even when the voice activity is not foreground. */
@Composable
internal fun LiveStatusLine() {
    val state by org.ecangi.agent.voice.live.LiveVoiceService.state.collectAsState()
    val pending by org.ecangi.agent.voice.live.LiveVoiceService.approvals.pending.collectAsState()
    val context = LocalContext.current
    if (state.active || pending != null) Text(
        if (pending != null) "Eagle Live — بانتظار موافقتك" else "Eagle Live — " + state.status,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary
    )
    if (pending != null) Button(
        onClick = { context.startActivity(org.ecangi.agent.voice.live.LiveVoiceService.reviewIntent(context)) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)
    ) { Text("عرض طلب الموافقة") }
}

/** The existing owner Stop is a single in-chat bar, not a floating control.
 * External-app emergency access remains in the existing notification (and safety fallback).
 */
@Composable
internal fun OwnerStopBar() {
    val context = LocalContext.current.applicationContext
    var stopped by remember(context) { mutableStateOf(ScreenPolicy.stopped.get()) }
    DisposableEffect(context) {
        ScreenPolicy.attach(context)
        val listener: (Boolean) -> Unit = { stopped = it }
        ScreenPolicy.addStopListener(listener)
        stopped = ScreenPolicy.stopped.get()
        onDispose { ScreenPolicy.removeStopListener(listener) }
    }
    Button(
        onClick = {
            if (ScreenPolicy.stopped.get()) ScreenPolicy.resume(byOwner = true)
            else ScreenPolicy.stopAll(byOwner = true)
        },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(56.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (stopped) MaterialTheme.colorScheme.secondaryContainer else Color(0xFFC62828),
            contentColor = if (stopped) MaterialTheme.colorScheme.onSecondaryContainer else Color.White
        )
    ) { Text(if (stopped) "تفعيل Eagle" else "إيقاف Eagle") }
}
