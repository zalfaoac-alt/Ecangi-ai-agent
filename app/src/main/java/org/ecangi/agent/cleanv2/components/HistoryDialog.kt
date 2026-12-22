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
import org.ecangi.agent.cleanv2.AppLanguage
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.iaaa.deepmemory.TextIndex

internal fun historySubtitle(session: ChatSession): String = "${session.messages.size} رسالة"

/** A word typed in the search box matches a chat's title or any of its messages (Arabic letters normalised). */
internal fun historyMatches(session: ChatSession, query: String): Boolean {
    val q = TextIndex.normalize(query.trim())
    if (q.isEmpty()) return true
    return TextIndex.normalize(session.title).contains(q) || session.messages.any { TextIndex.normalize(it.content).contains(q) }
}

/** The main list, the archive or the trash; pinned chats come first and keep their own order. */
internal fun visibleSessions(
    sessions: List<ChatSession>, query: String, trash: Boolean, archived: Boolean = false
): List<ChatSession> =
    sessions.filter { it.trashed == trash && (trash || it.archived == archived) && historyMatches(it, query) }
        .sortedByDescending { it.pinned }

@Composable
private fun lang(): String = AppLanguage.current(LocalContext.current)

/** Pin and archive toggles of one chat; each writes only that chat. */
@Composable
private fun pinArchiveButtons(
    session: ChatSession, lang: String, change: (String, (ChatSession) -> ChatSession) -> Unit
) {
    TextButton(onClick = { change(session.id) { it.copy(pinned = !it.pinned) } }) {
        Text(HistoryText.pin(lang, session.pinned))
    }
    TextButton(onClick = { change(session.id) { it.copy(archived = !it.archived, pinned = false) } }) {
        Text(HistoryText.archive(lang, session.archived))
    }
}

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
    var archive by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<String?>(null) }
    var newTitle by remember { mutableStateOf("") }
    var saveError by remember { mutableStateOf(false) }
    fun moveToTrash(shown: ChatSession, toTrash: Boolean) {
        val saved = runCatching { ChatHistoryManager.setTrashed(context, shown, toTrash) }.getOrNull()
        saveError = saved == null
        if (saved != null) onChanged(sessions.map {
            if (it.id == saved.id) it.copy(trashed = saved.trashed, trashRevision = saved.trashRevision) else it
        })
    }
    fun change(id: String, edit: (ChatSession) -> ChatSession) {
        // Only the chat that was edited is written: newer messages of other chats on disk are never overwritten.
        runCatching { ChatHistoryManager.update(context) { saved -> saved.map { if (it.id == id) edit(it) else it } } }
        onChanged(sessions.map { if (it.id == id) edit(it) else it })
    }
    val shown = visibleSessions(sessions, query, trash, archive)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(HistoryText.title(lang(), trash, archive)) },
        text = {
            Column {
                if (saveError) Text("تعذّر تأكيد حفظ قرار السلة. افتح السجل مجددًا وحاول مرة أخرى.", color = MaterialTheme.colorScheme.error)
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("ابحث في المحادثات / Search") })
                if (!trash) TextButton(onClick = { archive = !archive }) {
                    Text(HistoryText.archiveSwitch(lang(), archive))
                }
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp)) {
                    if (shown.isEmpty()) item { Text(if (trash) "السلة فارغة." else "لا توجد محادثات.") }
                    items(shown, key = { it.id }) { session ->
                        Card(Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable(enabled = !trash) { onSelect(session) }) {
                            Column(Modifier.padding(12.dp)) {
                                if (renaming == session.id) {
                                    OutlinedTextField(newTitle, { newTitle = it }, Modifier.fillMaxWidth(), singleLine = true)
                                    Row {
                                        TextButton(onClick = {
                                            if (newTitle.isNotBlank()) change(session.id) { it.copy(title = newTitle.trim()) }
                                            renaming = null
                                        }) { Text("حفظ") }
                                        TextButton(onClick = { renaming = null }) { Text("إلغاء") }
                                    }
                                } else {
                                    Text(HistoryText.titled(session), style = MaterialTheme.typography.titleMedium)
                                    Text(historySubtitle(session), style = MaterialTheme.typography.bodySmall)
                                    Row {
                                        if (!trash) TextButton(onClick = { renaming = session.id; newTitle = session.title }) { Text("إعادة تسمية") }
                                        if (!trash) pinArchiveButtons(session, lang(), ::change)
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
