package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.iaaa.deepmemory.TextIndex

internal fun historySubtitle(session: ChatSession): String = "${session.messages.size} رسالة"

/** A word typed in the search box matches a chat's title or any of its messages (Arabic letters normalised). */
internal fun historyMatches(session: ChatSession, query: String): Boolean {
    val q = TextIndex.normalize(query.trim())
    if (q.isEmpty()) return true
    return TextIndex.normalize(session.title).contains(q) || session.messages.any { TextIndex.normalize(it.content).contains(q) }
}

internal fun visibleSessions(sessions: List<ChatSession>, query: String, trash: Boolean): List<ChatSession> =
    sessions.filter { it.trashed == trash && historyMatches(it, query) }

/** Past chats: search, rename, move to the chat trash and restore. Nothing here deletes a chat. */
@Composable
fun HistoryDialog(
    sessions: List<ChatSession>,
    onSelect: (ChatSession) -> Unit,
    onDismiss: () -> Unit,
    onChanged: (List<ChatSession>) -> Unit = {},
    activeRequest: String? = null
) {
    val context = LocalContext.current.applicationContext
    var query by remember { mutableStateOf("") }
    var trash by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<String?>(null) }
    var newTitle by remember { mutableStateOf("") }
    var saveError by remember { mutableStateOf(false) }
    var renameError by remember { mutableStateOf(false) }
    fun moveToTrash(shown: ChatSession, toTrash: Boolean) {
        val saved = runCatching { ChatHistoryManager.setTrashed(context, shown, toTrash) }.getOrNull()
        saveError = saved == null
        if (saved != null) onChanged(sessions.map {
            if (it.id == saved.id) it.copy(trashed = saved.trashed, trashRevision = saved.trashRevision) else it
        })
    }
    fun rename(shown: ChatSession) {
        if (newTitle.isBlank()) return
        val written = runCatching { ChatHistoryManager.rename(context, shown, newTitle) }.getOrNull()
        renameError = written == null
        if (written == null) return
        onChanged(sessions.map { if (it.id == written.id) it.copy(title = written.title) else it })
        renaming = null
    }
    val shown = visibleSessions(sessions, query, trash)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (trash) "سلة المحادثات" else "المحادثات السابقة") },
        text = {
            Column {
                if (saveError) Text("تعذّر تأكيد حفظ قرار السلة. افتح السجل مجددًا وحاول مرة أخرى.", color = MaterialTheme.colorScheme.error)
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("ابحث في المحادثات / Search") })
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp)) {
                    if (shown.isEmpty()) item { Text(if (trash) "السلة فارغة." else "لا توجد محادثات.") }
                    items(shown, key = { it.id }) { session ->
                        Card(Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable(enabled = !trash) { onSelect(session) }) {
                            Column(Modifier.padding(12.dp)) {
                                if (renaming == session.id) {
                                    OutlinedTextField(newTitle, { newTitle = it }, Modifier.fillMaxWidth(), singleLine = true)
                                    Row {
                                        TextButton(enabled = newTitle.isNotBlank(), onClick = { rename(session) }) { Text("حفظ") }
                                        TextButton(onClick = { renaming = null; renameError = false }) { Text("إلغاء") }
                                    }
                                    if (renameError) Text("لم يُحفظ الاسم الجديد. يمكنك إعادة المحاولة أو إلغاء التعديل.",
                                        color = MaterialTheme.colorScheme.error)
                                } else {
                                    Text(session.title, style = MaterialTheme.typography.titleMedium)
                                    Text(historySubtitle(session), style = MaterialTheme.typography.bodySmall)
                                    Row {
                                        if (!trash) TextButton(onClick = { renaming = session.id; newTitle = session.title; renameError = false }) { Text("إعادة تسمية") }
                                        TextButton(enabled = session.id != activeRequest, onClick = { moveToTrash(session, !trash) }) {
                                            Text(if (trash) "استرجاع" else "إلى السلة")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("إغلاق") } },
        dismissButton = { TextButton(onClick = { trash = !trash }) { Text(if (trash) "المحادثات" else "السلة") } }
    )
}
