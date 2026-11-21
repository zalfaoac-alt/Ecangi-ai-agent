package org.ecangi.agent.cleanv2.components

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.ecangi.agent.iaaa.AnswerSourceFlow

data class ChatMessage(val role: String, val content: String, val timestamp: Long = System.currentTimeMillis())

internal fun isUserMessage(message: ChatMessage): Boolean = message.role == "user"

@Composable
fun ChatMessageItem(message: ChatMessage, onSpeak: (String) -> Unit,
                    sourceLines: List<AnswerSourceFlow.Line>? = null) {
    val isUser = isUserMessage(message)
    val visibleContent = if (isUser) message.content else
        sourceLines?.joinToString("\n") { it.text } ?: AnswerSourceFlow.stripMarkdown(message.content)
    var selectedQuote by remember(message) { mutableStateOf<AnswerSourceFlow.Line?>(null) }
    val time = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date(message.timestamp))
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val copy = {
        clipboard.setText(AnnotatedString(visibleContent))
        Toast.makeText(context, "تم النسخ", Toast.LENGTH_SHORT).show()
    }

    if (isUser) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            Box(Modifier.widthIn(max = 300.dp)
                .clip(RoundedCornerShape(20.dp, 20.dp, 4.dp, 20.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant).padding(16.dp)) {
                SelectionContainer {
                    Text(message.content, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyLarge)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(time, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                IconButton(onClick = copy, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.ContentCopy, "Copy", Modifier.size(16.dp))
                }
            }
        }
    } else {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.Start) {
            if (sourceLines == null) {
                SelectionContainer {
                    Text(visibleContent, color = MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(vertical = 8.dp))
                }
            } else {
                Column {
                    sourceLines.forEach { line ->
                        if (line.status == AnswerSourceFlow.Status.SUPPORTED) {
                            Text(line.text, color = MaterialTheme.colorScheme.onSurface,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.clickable { selectedQuote = line }
                                    .padding(vertical = 6.dp))
                        } else {
                            Column(Modifier.padding(vertical = 6.dp)) {
                                SelectionContainer {
                                    Text(line.text.ifBlank { "[source]" },
                                        color = MaterialTheme.colorScheme.onSurface,
                                        style = MaterialTheme.typography.bodyLarge)
                                }
                                Text("غير موثّق", color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = copy, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.ContentCopy, "Copy", Modifier.size(16.dp))
                }
                IconButton(onClick = { onSpeak(visibleContent) },
                    modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.VolumeUp, "Listen", Modifier.size(18.dp))
                }
                Text(time, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    selectedQuote?.let { source ->
        AlertDialog(
            onDismissRequest = { selectedQuote = null },
            title = { Text("اقتباس من المصدر") },
            text = { Text("المصدر: " + source.sourceId + "\n" + source.quote) },
            confirmButton = {
                TextButton(onClick = { selectedQuote = null }) { Text("إغلاق") }
            }
        )
    }
}
