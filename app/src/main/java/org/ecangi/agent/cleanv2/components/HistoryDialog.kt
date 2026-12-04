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
import org.ecangi.agent.iaaa.deepmemory.MemoryDisclosures

internal fun historySubtitle(session: ChatSession): String = "${session.messages.size} رسالة"

/** A word typed in the search box matches a chat's title or any of its messages (Arabic letters normalised). */
internal fun historyMatches(session: ChatSession, query: String): Boolean {
    val q = TextIndex.normalize(query.trim())
    if (q.isEmpty()) return true
    return TextIndex.normalize(session.title).contains(q) || session.messages.any { TextIndex.normalize(it.content).contains(q) }
}

internal fun visibleSessions(sessions: List<ChatSession>, query: String, trash: Boolean): List<ChatSession> =
    sessions.filter { it.trashed == trash && historyMatches(it, query) }

internal fun commitHistoryEdit(save: () -> Unit, publish: () -> Unit): Boolean {
    if (runCatching(save).isFailure) return false
    publish()
    return true
}

@Composable
internal fun MemoryDisclosureBanner() {
    val failed by MemoryDisclosures.shared.failures.collectAsState()
    val note = MemoryDisclosures.notice(failed.keys)
    if (note.isNotBlank()) Text(note, Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.error)
}

/** Past chats: search, rename, move to the chat trash and restore. Nothing here deletes a chat. */
@Composable
fun HistoryDialog(
    sessions: List<ChatSession>,
    onSelect: (ChatSession) -> Unit,
    onDismiss: () -> Unit,
    onChanged: (List<ChatSession>) -> Unit = {}
) {
    val context = LocalContext.current.applicationContext
    var query by remember { mutableStateOf("") }
    var trash by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<String?>(null) }
    var newTitle by remember { mutableStateOf("") }
    fun change(id: String, edit: (ChatSession) -> ChatSession): Boolean {
        val savedAt = System.currentTimeMillis()
        fun patch(rows: List<ChatSession>) = rows.map { if (it.id == id) edit(it).copy(updatedAt = savedAt) else it }
        return commitHistoryEdit({
            // Edit only that chat under the store lock; never overwrite newer messages in another chat.
            ChatHistoryManager.updateUserEdit(context) { saved ->
                check(saved.any { it.id == id }) { "Chat is not in the saved history" }
                patch(saved)
            }
        }, { onChanged(patch(sessions)) })
    }
    val shown = visibleSessions(sessions, query, trash)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (trash) "سلة المحادثات" else "المحادثات السابقة") },
        text = {
            Column {
                MemoryDisclosureBanner()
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
                                        TextButton(onClick = {
                                            if (newTitle.isNotBlank() && change(session.id) { it.copy(title = newTitle.trim()) })
                                                renaming = null
                                        }) { Text("حفظ") }
                                        TextButton(onClick = { renaming = null }) { Text("إلغاء") }
                                    }
                                } else {
                                    Text(session.title, style = MaterialTheme.typography.titleMedium)
                                    Text(historySubtitle(session), style = MaterialTheme.typography.bodySmall)
                                    Row {
                                        if (!trash) TextButton(onClick = { renaming = session.id; newTitle = session.title }) { Text("إعادة تسمية") }
                                        TextButton(onClick = { change(session.id) { it.copy(trashed = !trash) } }) {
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
