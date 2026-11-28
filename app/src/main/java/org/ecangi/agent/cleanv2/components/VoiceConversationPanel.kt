package org.ecangi.agent.cleanv2.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.ecangi.agent.cleanv2.VoiceTurnState.Phase

/** The label and central indicator follow recognizer and playback state instead of a decorative waveform. */
@Composable
internal fun VoiceConversationPanel(
    phase: Phase,
    problem: String?,
    transcript: String,
    recognition: String?,
    voice: String?,
    onMute: () -> Unit,
    onEnd: () -> Unit,
    onInterrupt: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var showTranscript by remember { mutableStateOf(false) }
    BackHandler(onBack = onEnd)
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically)
    ) {
        Button(onClick = onEnd, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
            Text("إنهاء المحادثة")
        }
        val activeAudio = phase == Phase.USER_SPEAKING || phase == Phase.SPEAKING
        Surface(shape = CircleShape, color = if (activeAudio) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant) {
            Spacer(Modifier.size(72.dp))
        }
        Text(problem ?: voiceStatus(phase), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.titleLarge)
        recognition?.let { Text("لغة التعرّف المطلوبة: $it", style = MaterialTheme.typography.bodySmall) }
        voice?.let { Text("صوت Android محلّي: $it", style = MaterialTheme.typography.bodySmall) }
        when (phase) {
            Phase.SPEAKING -> OutlinedButton(onClick = onInterrupt) { Text("قاطع واحكي") }
            Phase.ERROR -> OutlinedButton(onClick = onMute) { Text("جرّب مرّة تانية") }
            Phase.MUTED -> OutlinedButton(onClick = onMute) { Text("شغّل الميكروفون") }
            Phase.STARTING, Phase.LISTENING, Phase.USER_SPEAKING, Phase.TRANSCRIBING, Phase.ENDPOINTING ->
                OutlinedButton(onClick = onMute) { Text("سكّت الميكروفون") }
            else -> Unit
        }
        TextButton(onClick = { showTranscript = !showTranscript }) {
            Text(if (showTranscript) "خبّي النصّ" else "فرجيني النصّ")
        }
        if (showTranscript) Text(transcript.ifBlank { "بعد ما في كلام مكتوب." })
    }
}

internal fun voiceStatus(phase: Phase): String = when (phase) {
    Phase.STARTING -> "عم جهّز الميكروفون…"
    Phase.LISTENING -> "عم بسمعك…"
    Phase.USER_SPEAKING -> "عم بسمع كلامك…"
    Phase.TRANSCRIBING -> "عم حوّل كلامك لنصّ…"
    Phase.ENDPOINTING -> "عم كمّل التعرّف عالكلام…"
    Phase.THINKING -> "عم فكّر…"
    Phase.BUFFERING -> "عم جهّز الجواب الصوتي…"
    Phase.SPEAKING -> "عم جاوبك…"
    Phase.INTERRUPTED -> "قطعت الصوت…"
    Phase.MUTED -> "الميكروفون مسكّر"
    Phase.ERROR -> "توقّفت المحادثة مؤقتًا"
    Phase.STOPPING -> "عم سكّر المحادثة…"
}
