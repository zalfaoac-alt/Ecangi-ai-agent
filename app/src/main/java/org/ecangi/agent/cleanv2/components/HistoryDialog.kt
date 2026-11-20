package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.ecangi.agent.cleanv2.ChatSession

internal fun historySubtitle(session: ChatSession): String = "${session.messages.size} رسالة"

@Composable
fun HistoryDialog(
    sessions: List<ChatSession>,
    onSelect: (ChatSession) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("المحادثات السابقة") },
        text = {
            LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp)) {
                if (sessions.isEmpty()) item { Text("لا توجد محادثات محفوظة.") }
                items(sessions, key = { it.id }) { session ->
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                            .clickable { onSelect(session) }
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Text(session.title, style = MaterialTheme.typography.titleMedium)
                            Text(historySubtitle(session), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("إغلاق") }
        }
    )
}
