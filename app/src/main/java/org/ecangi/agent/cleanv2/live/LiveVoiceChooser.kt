package org.ecangi.agent.cleanv2.live

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import org.ecangi.agent.R

internal val offeredLiveVoices = listOf(LiveVoice.Sulafat, LiveVoice.Algieba)

/** Opening the chooser alone does not open the microphone or call a provider. */
@Composable
internal fun LiveVoiceChooser(onClose: () -> Unit, onPlatform: () -> Unit, onCloud: (LiveVoice) -> Unit) {
    AlertDialog(onDismissRequest = onClose, title = { Text(stringResource(R.string.gemini_live_choice)) },
        text = {
            Column {
                Text(stringResource(R.string.gemini_live_disclosure))
                TextButton(onClick = onPlatform) { Text(stringResource(R.string.gemini_live_platform_option)) }
                offeredLiveVoices.forEach { voice ->
                    TextButton(onClick = { onCloud(voice) }) { Text("Gemini Live · ${voice.name}") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(android.R.string.cancel)) } })
}
