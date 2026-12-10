package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp

internal fun showVoiceInput(input: String): Boolean = input.isBlank()
internal fun showBackgroundTaskButton(input: String, busy: Boolean) = !busy && input.isNotBlank()

@Composable
fun ChatInputBar(
    input: String,
    onInputChange: (String) -> Unit,
    busy: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onAttach: () -> Unit,
    onVoice: () -> Unit,
    onBackgroundTask: () -> Unit = {},
    listening: Boolean = false,
    attachment: String? = null,
    onRemoveAttachment: () -> Unit = {},
    onTalk: (() -> Unit)? = null,
    talking: Boolean = false
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(8.dp).navigationBarsPadding().imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        attachment?.let { Box(Modifier.fillMaxWidth().padding(start = 48.dp, bottom = 6.dp)) { AttachmentThumb(it, 64, onRemoveAttachment) } }
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            PressIconButton(
                onClick = onAttach,
                enabled = !busy,
                modifier = Modifier.padding(bottom = 4.dp),
                colors = IconButtonDefaults.iconButtonColors(
                    contentColor = EaglePalette.Subtle, disabledContentColor = EaglePalette.Subtle.copy(alpha = .38f)
                )
            ) { Icon(Icons.Default.AttachFile, contentDescription = "Attach image or PDF") }

            OutlinedTextField(
                value = input,
                onValueChange = onInputChange,
                modifier = Modifier.weight(1f),
                placeholder = { Text(androidx.compose.ui.res.stringResource(org.ecangi.agent.R.string.chat_input_hint)) },
                // What you type follows its own language: Arabic from the right, other languages from the left.
                textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
                maxLines = 5,
                shape = RoundedCornerShape(24.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.outline,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface
                )
            )
            Spacer(Modifier.width(8.dp))
            if (busy) {
                IconButton(onClick = onStop, modifier = Modifier.padding(bottom = 4.dp)) {
                    Icon(Icons.Default.Stop, contentDescription = "Stop response")
                }
            } else if (showVoiceInput(input) && !listening && attachment == null) {
                // 🗣 voice conversation: speak, Eagle answers aloud and listens again (tap again to end).
                if (onTalk != null) PressIconButton(onClick = onTalk, modifier = Modifier.padding(bottom = 4.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = if (talking) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)) {
                    Icon(Icons.Default.GraphicEq, contentDescription = "Voice conversation")
                }
                PressIconButton(
                    onClick = onVoice,
                    enabled = !busy,
                    modifier = Modifier.padding(bottom = 4.dp)
                ) {
                    Icon(Icons.Default.Mic, contentDescription = "Voice input",
                        tint = MaterialTheme.colorScheme.primary)
                }
            } else {
                // While dictating: the red microphone stops listening; nothing is sent until the owner presses Send.
                if (listening) IconButton(onClick = onVoice, modifier = Modifier.padding(bottom = 4.dp)) {
                    Icon(Icons.Default.Mic, contentDescription = "Stop listening", tint = MaterialTheme.colorScheme.error)
                }
                if (input.isNotBlank() || attachment != null) PressIconButton(
                    onClick = onSend,
                    enabled = !busy,
                    modifier = Modifier.padding(bottom = 4.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    if (busy) CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = MaterialTheme.colorScheme.surface,
                        strokeWidth = 2.dp
                    )
                    else Icon(Icons.Default.ArrowUpward, contentDescription = "Send")
                }
            }
        }
        if (showBackgroundTaskButton(input, busy)) TextButton(onClick = onBackgroundTask) {
            Text("مهمة خلفية")
        }
        Text(
            androidx.compose.ui.res.stringResource(org.ecangi.agent.R.string.chat_disclaimer),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
            textAlign = TextAlign.Center
        )
    }
}
