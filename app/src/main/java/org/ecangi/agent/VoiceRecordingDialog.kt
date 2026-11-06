package org.ecangi.agent

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** Modal display only: recorder and STT remain owned by ManualVoiceController. */
@Composable
fun VoiceRecordingDialog(
    state: VoiceState,
    level: Float,
    onStop: () -> Unit
) {
    if (state == VoiceState.IDLE) return
    var elapsedSeconds by remember(state == VoiceState.LISTENING) { mutableIntStateOf(0) }
    LaunchedEffect(state) {
        if (state == VoiceState.LISTENING) {
            while (true) { delay(1000); elapsedSeconds++ }
        }
    }
    AlertDialog(
        onDismissRequest = {}, // Back/outside taps must not stop or hide active recording.
        shape = RoundedCornerShape(24.dp),
        title = { Text(if (state == VoiceState.LISTENING) "Recording voice" else "Transcribing speech") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Text(if (state == VoiceState.LISTENING) "🎙" else "…", style = MaterialTheme.typography.displayLarge)
                Spacer(Modifier.height(16.dp))
                if (state == VoiceState.LISTENING) {
                    Canvas(Modifier.fillMaxWidth().height(76.dp)) {
                        val bars = 21
                        for (i in 0 until bars) {
                            val distance = kotlin.math.abs(i - bars / 2f) / (bars / 2f)
                            val heightFactor = (0.08f + level.coerceIn(0f, 1f) * (1f - distance * 0.65f)).coerceIn(0.08f, 1f)
                            val x = size.width * (i + 0.5f) / bars
                            val half = size.height * heightFactor / 2f
                            drawLine(
                                color = androidx.compose.ui.graphics.Color(0xFF1976D2),
                                start = Offset(x, size.height / 2f - half),
                                end = Offset(x, size.height / 2f + half),
                                strokeWidth = 5.dp.toPx(),
                                cap = StrokeCap.Round
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("%02d:%02d".format(elapsedSeconds / 60, elapsedSeconds % 60))
                    Text("Microphone active • silence does not stop recording", style = MaterialTheme.typography.bodySmall)
                } else {
                    CircularProgressIndicator(Modifier.padding(16.dp))
                    Text("Converting audio to text. Please wait.", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            if (state == VoiceState.LISTENING) {
                Button(onClick = onStop) { Text("■ Stop recording") }
            }
        }
    )
}
