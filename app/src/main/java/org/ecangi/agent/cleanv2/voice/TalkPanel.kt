package org.ecangi.agent.cleanv2.voice

import android.Manifest
import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import org.ecangi.agent.cleanv2.AppLanguage
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.screen.ScreenPolicy

/** Pure: what the panel says, and what its one large button does, at each moment of the conversation. */
internal object TalkWords {
    fun state(phase: TalkPhase): String = when (phase) {
        TalkPhase.OFF -> ""
        TalkPhase.LISTENING -> tr("أسمعك، تكلّم.")
        TalkPhase.THINKING -> tr("أعمل على طلبك.")
        TalkPhase.SPEAKING -> tr("أتكلّم الآن.")
        TalkPhase.ASKING -> tr("أنتظر إذنك: نعم أو لا.")
        TalkPhase.PAUSED -> tr("الحديث متوقف، والميكروفون مغلق.")
    }

    /** Null when the card on top has the buttons. */
    fun button(phase: TalkPhase, heard: Boolean): String? = when (phase) {
        TalkPhase.LISTENING -> if (heard) tr("أرسل الآن") else tr("أغلق الميكروفون")
        TalkPhase.THINKING -> tr("أوقف العمل وتكلّم")
        TalkPhase.SPEAKING -> tr("قاطع وتكلّم")
        TalkPhase.PAUSED -> tr("تابع الحديث")
        TalkPhase.OFF, TalkPhase.ASKING -> null
    }

    /** What is read when a turn ends: the answer, or why there is none. */
    fun ending(failed: Boolean, answer: String?, error: String): String =
        if (!failed && answer != null) answer else error.ifBlank { tr("لم يصل جواب. أعد سؤالك.") }
}

/** What the conversation must know of the chat around it. */
internal data class TalkTurn(val busy: Boolean, val answer: () -> String?, val failed: Boolean, val error: String,
    val asking: Boolean)

/** The button in the message bar that starts a conversation by voice. */
@Composable
internal fun talkButton(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    if (remember { !VoiceInput(context).available }) return
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) TalkSwitch.start() else VoiceControls.fail(VoiceText.Key.NO_PERMISSION, AppLanguage.current(
            context))
    }
    IconButton(modifier = modifier.testTag("eagle-talk"), onClick = {
        if (VoiceInput.permitted(context)) TalkSwitch.start() else ask.launch(Manifest.permission.RECORD_AUDIO)
    }) { Icon(Icons.Default.RecordVoiceOver, contentDescription = tr("تحدّث مع Eagle بالصوت")) }
}

/** The conversation itself, above the message bar, as long as it is on. Another chat or another app ends it. */
@Composable
internal fun talkPanel(chatId: String, turn: TalkTurn, chat: TalkChat) {
    val on by TalkSwitch.on.collectAsState(Dispatchers.Main.immediate)
    DisposableEffect(chatId) { onDispose { TalkSwitch.off() } }
    if (on) openTalk(turn, chat)
}

@Composable
private fun openTalk(turn: TalkTurn, chat: TalkChat) {
    val context = LocalContext.current
    val current by rememberUpdatedState(chat)
    val phone = remember { TalkPhone(context, chat) { current } }
    val phase by phone.phase.collectAsState(Dispatchers.Main.immediate)
    val words by phone.words.collectAsState(Dispatchers.Main.immediate)
    talkEndsWith(phone)
    LaunchedEffect(phone) { VoiceOutput.now.collect { phone.reads(it) } }
    LaunchedEffect(turn.asking) { phone.talk.asking(turn.asking, turn.busy) }
    var worked by remember { mutableStateOf(false) }
    LaunchedEffect(turn.busy) {
        if (turn.busy) phone.talk.working()
        else if (worked) phone.talk.answered(TalkWords.ending(turn.failed, turn.answer(), turn.error))
        worked = turn.busy
    }
    Card(Modifier.fillMaxWidth().padding(horizontal = 8.dp).testTag("eagle-talk-panel")) {
        Column(Modifier.padding(12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            Text(TalkWords.state(phase), Modifier.testTag("eagle-talk-state")
                .semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.titleMedium)
            if (words.isNotBlank()) Text(words, Modifier.fillMaxWidth().testTag("eagle-talk-words"),
                style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content),
                textAlign = TextAlign.Center, maxLines = 4, overflow = TextOverflow.Ellipsis)
            TalkWords.button(phase, words.isNotBlank())?.let { label ->
                Button(onClick = { phone.talk.tap() }, Modifier.fillMaxWidth().heightIn(min = 64.dp)
                    .testTag("eagle-talk-tap")) {
                    Text(label, style = MaterialTheme.typography.titleMedium)
                }
            }
            Row(Modifier.fillMaxWidth(), Arrangement.Center) {
                TextButton(onClick = { TalkSwitch.off() }, Modifier.testTag("eagle-talk-end")) {
                    Text(tr("أنهِ الحديث")) }
            }
        }
    }
}

/** It starts with the panel and ends with it, with Eagle's Stop, and when the app leaves the screen. */
@Composable
private fun talkEndsWith(phone: TalkPhone) {
    val context = LocalContext.current
    val view = LocalView.current
    val screen = LocalLifecycleOwner.current
    DisposableEffect(phone, screen) {
        view.keepScreenOn = true  // a screen that goes dark would close the microphone in the middle of his sentence
        val away = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && (context as? Activity)
                ?.isChangingConfigurations != true) TalkSwitch.off()
        }
        screen.lifecycle.addObserver(away)
        val stopped: (Boolean) -> Unit = { stop -> if (stop) TalkSwitch.off() }
        ScreenPolicy.addStopListener(stopped)
        phone.talk.start()
        onDispose {
            view.keepScreenOn = false
            screen.lifecycle.removeObserver(away)
            ScreenPolicy.removeStopListener(stopped)
            phone.talk.end()
        }
    }
}
