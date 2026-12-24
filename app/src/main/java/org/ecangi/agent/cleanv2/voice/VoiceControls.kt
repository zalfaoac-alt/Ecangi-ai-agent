package org.ecangi.agent.cleanv2.voice

import android.Manifest
import android.content.pm.PackageManager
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.ecangi.agent.cleanv2.AppLanguage

/** One line of voice status shown above the message box: listening, or why voice could not start. */
object VoiceControls {
    private val line = MutableStateFlow("")
    val message: StateFlow<String> = line
    fun set(text: String) { line.value = text }
}

/** Microphone button: tap to dictate into the message box, tap again to stop. Words are added, never replace text. */
@Composable
internal fun voiceMicButton(input: String, onInput: (String) -> Unit, enabled: Boolean) {
    val context = LocalContext.current
    val lang = remember { AppLanguage.current(context) }
    val voice = remember { VoiceInput(context) }
    var listening by remember { mutableStateOf(false) }
    val typedBefore = remember { mutableStateOf("") }
    DisposableEffect(Unit) { onDispose { voice.stop(); VoiceControls.set("") } }
    fun say(key: VoiceText.Key) = VoiceControls.set(VoiceText.text(key, lang))
    fun begin() {
        if (!voice.available) { say(VoiceText.Key.NO_RECOGNIZER); return }
        typedBefore.value = input
        listening = true
        say(VoiceText.Key.LISTENING)
        voice.start(lang,
            onHeard = { heard, _ -> onInput(VoiceText.mergeDictation(typedBefore.value, heard)) },
            onFailure = { key -> say(key) },
            onEnd = {
                listening = false
                if (VoiceControls.message.value == VoiceText.text(VoiceText.Key.LISTENING, lang)) VoiceControls.set("")
            })
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) begin() else say(VoiceText.Key.NO_PERMISSION)
    }
    val label = VoiceText.text(if (listening) VoiceText.Key.STOP_MIC else VoiceText.Key.MIC, lang)
    IconButton(enabled = enabled, onClick = {
        when {
            listening -> { voice.stop(); listening = false; VoiceControls.set("") }
            hasMicPermission(context) -> begin()
            else -> ask.launch(Manifest.permission.RECORD_AUDIO)
        }
    }) { Icon(if (listening) Icons.Default.MicOff else Icons.Default.Mic, contentDescription = label) }
}

/** Speaker button on an answer: tap reads it aloud or stops; long press changes the reading speed. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun readAloudButton(messageId: String, markdown: String) {
    val context = LocalContext.current
    val lang = remember { AppLanguage.current(context) }
    val speaking by VoiceOutput.speaking.collectAsState()
    val mine = speaking == messageId
    val label = VoiceText.text(if (mine) VoiceText.Key.STOP_READING else VoiceText.Key.READ, lang)
    Box(
        Modifier.size(36.dp).combinedClickable(
            onClick = {
                if (mine) VoiceOutput.stop()
                else VoiceOutput.read(context, messageId, markdown, lang) {
                    VoiceControls.set(VoiceText.text(it, lang))
                }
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
        Icon(icon, contentDescription = label, modifier = Modifier.size(16.dp))
    }
}

private fun hasMicPermission(context: android.content.Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
