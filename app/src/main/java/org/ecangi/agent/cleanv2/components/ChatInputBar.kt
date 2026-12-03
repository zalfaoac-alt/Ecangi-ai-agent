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
import androidx.compose.runtime.*
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Close
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
    talking: Boolean = false,
    stoppingAudio: Boolean = false
) {
    var menuOpen by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier.fillMaxWidth().padding(8.dp).navigationBarsPadding().imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        attachment?.let { Box(Modifier.fillMaxWidth().padding(start = 48.dp, bottom = 6.dp)) { AttachmentThumb(it, 64, onRemoveAttachment) } }
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Box {
                IconButton(onClick = { menuOpen = true }, enabled = !busy) {
                    Icon(Icons.Default.MoreVert, contentDescription = "More actions")
                }
                DropdownMenu(expanded = menuOpen && !busy, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text("إرفاق ملف") }, onClick = { menuOpen = false; onAttach() })
                    if (input.isNotBlank() || attachment != null) {
                        DropdownMenuItem(text = { Text("إملاء صوتي") }, onClick = { menuOpen = false; onVoice() })
                        if (onTalk != null) DropdownMenuItem(text = { Text("Gemini Live") },
                            onClick = { menuOpen = false; onTalk() })
                    }
                    if (showBackgroundTaskButton(input, busy)) DropdownMenuItem(
                        text = { Text("مهمة خلفية") }, onClick = { menuOpen = false; onBackgroundTask() })
                }
            }

            OutlinedTextField(
                value = input,
                onValueChange = onInputChange,
                modifier = Modifier.weight(1f),
                placeholder = { Text("Message Eagle...") },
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
            if (talking && onTalk != null) {
                IconButton(onClick = onTalk) { Icon(Icons.Default.Close, contentDescription = "End voice conversation", tint = MaterialTheme.colorScheme.error) }
            } else if (busy) {
                IconButton(onClick = onStop, modifier = Modifier.padding(bottom = 4.dp)) {
                    Icon(Icons.Default.Stop, contentDescription = if (stoppingAudio) "Stop audio" else "Stop response")
                }
            } else if (showVoiceInput(input) && !listening && attachment == null) {
                // 🗣 voice conversation: speak, Eagle answers aloud and listens again (tap again to end).
                if (onTalk != null) IconButton(onClick = onTalk, modifier = Modifier.padding(bottom = 4.dp)
                    .semantics { contentDescription = "Gemini Live" }) {
                    Icon(Icons.Default.GraphicEq, contentDescription = "Gemini Live", tint = MaterialTheme.colorScheme.primary)
                }
                IconButton(
                    onClick = onVoice,
                    enabled = !busy,
                    modifier = Modifier.padding(bottom = 4.dp)
                ) {
                    Icon(Icons.Default.Mic, contentDescription = "Voice input",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                // While dictating: the red microphone stops listening; nothing is sent until the owner presses Send.
                if (listening) IconButton(onClick = onVoice, modifier = Modifier.padding(bottom = 4.dp)) {
                    Icon(Icons.Default.Mic, contentDescription = "Stop listening", tint = MaterialTheme.colorScheme.error)
                }
                if (input.isNotBlank() || attachment != null) IconButton(
                    onClick = onSend,
                    enabled = !busy,
                    modifier = Modifier.padding(bottom = 4.dp),
                    colors = IconButtonDefaults.iconButtonColors(
                        containerColor = MaterialTheme.colorScheme.onSurface,
                        contentColor = MaterialTheme.colorScheme.surface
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
        Text(
            "Eagle can make mistakes. Check important info.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
            textAlign = TextAlign.Center
        )
    }
}
