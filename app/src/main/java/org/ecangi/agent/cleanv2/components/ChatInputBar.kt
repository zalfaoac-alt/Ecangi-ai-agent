package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.cleanv2.voice.VoiceControls
import org.ecangi.agent.cleanv2.voice.VoiceInput
import org.ecangi.agent.cleanv2.voice.talkButton
import org.ecangi.agent.cleanv2.voice.voiceBar
import org.ecangi.agent.cleanv2.voice.voiceMicButton

internal fun showBackgroundTaskButton(input: String, busy: Boolean) = !busy && input.isNotBlank()

@Composable
fun ChatInputBar(
    input: String,
    onInputChange: (String) -> Unit,
    busy: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onAttach: () -> Unit,
    onBackgroundTask: () -> Unit = {},
    attachments: List<String> = emptyList(),
    onRemoveAttachment: (String) -> Unit = {},
    onCamera: () -> Unit = {}
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(8.dp).navigationBarsPadding().imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (attachments.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
            .padding(start = 48.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            attachments.forEach { name -> AttachmentThumb(name, 64, { onRemoveAttachment(name) }) }
        }
        voiceBar(busy)
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            PressIconButton(
                onClick = onAttach,
                enabled = !busy,
                modifier = Modifier.padding(bottom = 4.dp).why(WhyNot.answering(busy)),
                colors = IconButtonDefaults.iconButtonColors(
                    contentColor = EaglePalette.Subtle, disabledContentColor = EaglePalette.Subtle.copy(alpha = .38f)
                )
            ) { Icon(Icons.Default.AttachFile, contentDescription = tr("إرفاق صورة أو ملف")) }
            PressIconButton(
                onClick = onCamera,
                enabled = !busy,
                modifier = Modifier.padding(bottom = 4.dp).why(WhyNot.answering(busy)),
                colors = IconButtonDefaults.iconButtonColors(
                    contentColor = EaglePalette.Subtle, disabledContentColor = EaglePalette.Subtle.copy(alpha = .38f)
                )
            ) { Icon(Icons.Default.PhotoCamera, contentDescription = tr("التقاط صورة")) }

            OutlinedTextField(
                value = input,
                onValueChange = { VoiceControls.typed(); onInputChange(it) },
                modifier = Modifier.weight(1f),
                placeholder = { Text(androidx.compose.ui.res.stringResource(
                    org.ecangi.agent.R.string.chat_input_hint)) },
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
            if (!busy) voiceMicButton(input, onInputChange, true)
            Spacer(Modifier.width(8.dp))
            if (busy) {
                // The same place, size and weight as Send, in the colour of Stop: impossible to miss while Eagle works.
                PressIconButton(onClick = onStop, enabled = true, modifier = Modifier.padding(bottom = 4.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Icon(Icons.Default.Stop, contentDescription = tr("إيقاف الرد")) }
            } else {
                if (input.isBlank() && attachments.isEmpty()) talkButton(Modifier.padding(bottom = 4.dp))
                else PressIconButton(
                    onClick = { VoiceInput.closeAll(); onSend() },
                    enabled = !busy,
                    modifier = Modifier.padding(bottom = 4.dp).why(WhyNot.answering(busy)),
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
                    else Icon(Icons.Default.ArrowUpward, contentDescription = tr("إرسال"))
                }
            }
        }
        if (showBackgroundTaskButton(input, busy)) TextButton(onClick = { VoiceInput.closeAll(); onBackgroundTask() }) {
            Text(tr("مهمة خلفية"))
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
