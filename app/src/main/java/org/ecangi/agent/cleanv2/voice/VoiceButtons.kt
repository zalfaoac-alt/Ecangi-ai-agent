package org.ecangi.agent.cleanv2.voice

import android.Manifest
import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import org.ecangi.agent.cleanv2.components.WhyNot
import org.ecangi.agent.cleanv2.components.why
import org.ecangi.agent.cleanv2.AppLanguage

/** Pure: the words a screen reader says for the state of the microphone (VOI-12). */
internal fun micState(phase: MicPhase, refused: Boolean): VoiceText.Key = when {
    phase == MicPhase.OPENING || phase == MicPhase.LISTENING || phase == MicPhase.HEARING -> VoiceText.Key.MIC_OPEN
    refused -> VoiceText.Key.MIC_BLOCKED
    else -> VoiceText.Key.MIC_CLOSED
}

/**
 * Microphone button: tap to dictate into the message box, tap again to stop. Words are added, never replace text, and
 * never sent by themselves. Leaving the screen closes the microphone.
 */
@Composable
internal fun voiceMicButton(input: String, onInput: (String) -> Unit, enabled: Boolean) {
    val context = LocalContext.current
    val lang = remember { AppLanguage.current(context) }
    val voice = remember { VoiceInput(context) }
    val phase by VoiceControls.phase.collectAsState(Dispatchers.Main.immediate)
    var refused by remember { mutableStateOf(false) }
    val box by rememberUpdatedState(input)
    val write by rememberUpdatedState(onInput)
    // The box as last written, because the screen redraws a moment after each word.
    val latest = remember { arrayOf(input) }
    latest[0] = box
    val screen = LocalLifecycleOwner.current
    DisposableEffect(screen) {
        val away = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) voice.cancel()
            if (event == Lifecycle.Event.ON_RESUME && VoiceInput.permitted(context)) refused = false
        }
        screen.lifecycle.addObserver(away)
        onDispose { screen.lifecycle.removeObserver(away); voice.cancel(); VoiceControls.typed() }
    }
    fun begin() = voice.start(lang, VoiceTarget({ latest[0] }, DictatedWords.current) { text ->
        latest[0] = text; write(text)
    })
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        refused = !granted
        if (granted) begin() else VoiceControls.fail(VoiceText.Key.NO_PERMISSION, lang)
    }
    val open = voice.listening && phase != MicPhase.OFF
    val label = VoiceText.text(if (open) VoiceText.Key.STOP_MIC else VoiceText.Key.MIC, lang)
    val state = VoiceText.text(micState(phase, refused), lang)
    IconButton(enabled = enabled, colors = micColours(open),
        modifier = Modifier.testTag("eagle-mic").why(WhyNot.answering(!enabled)).semantics { stateDescription = state },
        onClick = {
            when {
                voice.listening -> voice.stop()
                TalkSwitch.on.value -> { TalkSwitch.off(); begin() }
                VoiceInput.permitted(context) -> begin()
                else -> { VoiceOutput.stop(); ask.launch(Manifest.permission.RECORD_AUDIO) }
            }
        }) {
        Icon(micIcon(open, refused), contentDescription = label)
    }
}

@Composable
private fun micColours(open: Boolean) =
    if (!open) IconButtonDefaults.iconButtonColors() else IconButtonDefaults.filledIconButtonColors(
        containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError)

private fun micIcon(open: Boolean, refused: Boolean) =
    if (open) Icons.Default.Stop else if (refused) Icons.Default.MicOff else Icons.Default.Mic

/** Speaker button on an answer: tap reads it aloud or stops; long press changes the reading speed. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun readAloudButton(messageId: String, markdown: String) {
    val context = LocalContext.current
    val lang = remember { AppLanguage.current(context) }
    val speaking by VoiceOutput.speaking.collectAsState(Dispatchers.Main.immediate)
    val mine = speaking == messageId
    val label = VoiceText.text(if (mine) VoiceText.Key.STOP_READING else VoiceText.Key.READ, lang)
    Box(
        Modifier.size(48.dp).testTag("eagle-read-aloud").combinedClickable(
            onClickLabel = label,
            onLongClickLabel = VoiceText.text(VoiceText.Key.SPEED, lang),
            role = androidx.compose.ui.semantics.Role.Button,
            onClick = {
                TalkSwitch.off()
                VoiceInput.closeAll()
                VoiceControls.typed()
                if (mine) VoiceOutput.stop()
                else VoiceOutput.read(context, messageId, markdown, lang) { VoiceControls.fail(it, lang) }
            },
            onLongClick = {
                val rate = VoiceOutput.cycleRate(context)
                val note = VoiceText.text(VoiceText.Key.SPEED, lang) + " ×" + rate
                Toast.makeText(context, note, Toast.LENGTH_SHORT).show()
            }
        ),
        contentAlignment = Alignment.Center
    ) {
        val icon = if (mine) Icons.Default.Stop else Icons.Default.VolumeUp
        Icon(icon, contentDescription = label, modifier = Modifier.size(18.dp))
    }
}

/** Another chat, or no chat: nothing is read that is no longer on the screen, nor written into another chat's box. */
@Composable
internal fun voiceStaysWithChat(sessionId: String) {
    val context = LocalContext.current
    DisposableEffect(sessionId) {
        onDispose {
            VoiceInput.closeAll()
            if ((context as? Activity)?.isChangingConfigurations != true) {
                VoiceOutput.stop()
                DictatedWords.current.forget()
            }
        }
    }
}
