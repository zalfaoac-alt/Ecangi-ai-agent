package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.ChatLeftovers
import org.ecangi.agent.cleanv2.HistoryEdit
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.AppLanguage
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.deepmemory.TextIndex

internal fun historySubtitle(session: ChatSession): String = tr("عدد الرسائل: %s", session.messages.size) +
    (if (session.project.isBlank()) "" else " · 📁 " + session.project) +
    if (session.archived) " · " + tr("مؤرشفة") else ""

/** A word typed in the search box matches a chat's title or any of its messages (Arabic letters normalised). */
internal fun historyMatches(session: ChatSession, query: String): Boolean {
    val q = TextIndex.normalize(query.trim())
    if (q.isEmpty()) return true
    return TextIndex.normalize(session.title).contains(q) || session.messages.any { TextIndex.normalize(it.content).contains(q) }
}

/**
 * The main list, the archive or the trash; pinned chats come first and keep their own order. Words he searches for are
 * looked up in the main list and the archive together, so an archived chat is never "not found".
 */
internal fun visibleSessions(
    sessions: List<ChatSession>, query: String, trash: Boolean, archived: Boolean = false
): List<ChatSession> =
    sessions.filter { it.trashed == trash && (trash || query.isNotBlank() || it.archived == archived) && historyMatches(it, query) }
        .sortedByDescending { it.pinned }

@Composable
private fun lang(): String = AppLanguage.current(LocalContext.current)

/** Pin and archive toggles of one chat; each writes only that chat. */
@Composable
private fun pinArchiveButtons(
    session: ChatSession, lang: String, change: (String, (ChatSession) -> ChatSession) -> Unit
) {
    TextButton(onClick = { change(session.id) { it.copy(pinned = !session.pinned) } }) {
        Text(HistoryText.pin(lang, session.pinned))
    }
    TextButton(onClick = { change(session.id) { it.copy(archived = !session.archived, pinned = false) } }) {
        Text(HistoryText.archive(lang, session.archived))
    }
}

/** What the buttons of one chat do; [trash] is null while Eagle still answers in it. */
private class ChatSteps(val rename: () -> Unit, val trash: (() -> Unit)?, val delete: () -> Unit)

/** Rename, project, export, pin, archive and trash of one chat; the buttons wrap on a narrow screen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun chatActions(
    session: ChatSession, known: List<String>, steps: ChatSteps, change: (String, (ChatSession) -> ChatSession) -> Unit
) {
    val trash = session.trashed
    var placing by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    FlowRow {
        if (!trash) {
            TextButton(onClick = steps.rename) { Text(tr("إعادة تسمية")) }
            TextButton(onClick = { placing = true }) { Text(tr("مشروع")) }
            TextButton(onClick = { sharing = true }) { Text(tr("مشاركة")) }
            pinArchiveButtons(session, lang(), change)
        }
        TextButton(enabled = steps.trash != null, modifier = Modifier.why(WhyNot.answering(steps.trash == null)),
            onClick = { steps.trash?.invoke() }) {
            Text(if (trash) tr("استرجاع") else tr("إلى السلة"))
        }
        if (trash) TextButton(onClick = steps.delete) { Text(tr("حذف نهائي"), color = MaterialTheme.colorScheme.error) }
    }
    if (sharing) shareChatDialog(session) { sharing = false }
    if (placing) projectDialog(session, known,
        { name -> change(session.id) { it.copy(project = name) } }) { placing = false }
}

/** Past chats: search, rename, group by project, share, move to the chat trash, restore, and delete from there for good. */
@Composable
fun HistoryDialog(
    sessions: List<ChatSession>,
    /** The chat he opened and the words he was searching for, if any. */
    onSelect: (ChatSession, String) -> Unit,
    onDismiss: () -> Unit,
    onChanged: (List<ChatSession>) -> Unit = {},
    activeRequest: String? = null,
    onNewInProject: (String) -> Unit = {}
) {
    val context = LocalContext.current.applicationContext
    var query by remember { mutableStateOf("") }
    var trash by remember { mutableStateOf(false) }
    var archive by remember { mutableStateOf(false) }
    var project by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf<String?>(null) }
    var newTitle by remember { mutableStateOf("") }
    var saveError by remember { mutableStateOf(false) }
    var editError by remember { mutableStateOf(false) }
    var leftovers by remember { mutableStateOf(ChatLeftovers(context).waiting()) }
    var deleting by remember { mutableStateOf(emptyList<ChatSession>()) }
    fun moveToTrash(shown: ChatSession, toTrash: Boolean) {
        val saved = runCatching { ChatHistoryManager.setTrashed(context, shown, toTrash) }.getOrNull()
        saveError = saved == null
        if (saved != null) onChanged(sessions.map {
            if (it.id == saved.id) it.copy(trashed = saved.trashed, trashRevision = saved.trashRevision) else it
        })
    }
    fun change(id: String, edit: (ChatSession) -> ChatSession) {
        // Only the chat that was edited is written: newer messages of other chats on disk are never overwritten.
        val next = HistoryEdit.apply(sessions, id, edit) { ChatHistoryManager.update(context, it) }
        editError = next == null
        next?.let(onChanged)
    }
    val projects = ChatProjects.names(sessions)
    val shown = visibleSessions(ChatProjects.of(sessions, project.takeIf { it in projects }), query, trash, archive)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(HistoryText.title(lang(), trash, archive)) },
        text = {
            Column {
                if (saveError) Text(tr("تعذّر تأكيد حفظ قرار السلة. افتح السجل مجددًا وحاول مرة أخرى."), color = MaterialTheme.colorScheme.error, modifier = Modifier.announced())
                if (leftovers > 0) Text(tr("حُذفت المحادثة، لكن ملخصها أو ما بقي منها في البحث لم يُمحَ بعد. سيعيد Eagle المحاولة وحده."),
                    Modifier.testTag("eagle-chat-leftovers").announced(), color = MaterialTheme.colorScheme.error)
                if (editError) Text(tr("تعذّر حفظ هذا التغيير على الهاتف، فلم يتغيّر شيء. حاول مرة أخرى."), color = MaterialTheme.colorScheme.error, modifier = Modifier.announced())
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(tr("ابحث في المحادثات")) })
                if (!trash) projectFilter(projects, project) { project = it }
                project.takeIf { !trash && activeRequest == null && it in projects }?.let { name ->
                    TextButton(onClick = { onNewInProject(name) }) { Text(tr("محادثة جديدة في هذا المشروع")) }
                }
                val binned = sessions.filter { it.trashed }
                if (trash && binned.isNotEmpty()) TextButton(onClick = { deleting = binned }) {
                    Text(tr("إفراغ السلة (%s)", binned.size), color = MaterialTheme.colorScheme.error)
                }
                if (!trash) TextButton(onClick = { archive = !archive }) {
                    Text(HistoryText.archiveSwitch(lang(), archive))
                }
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp)) {
                    if (shown.isEmpty()) item { Text(if (trash) tr("السلة فارغة.") else tr("لا توجد محادثات.")) }
                    items(shown, key = { it.id }) { session ->
                        Card(Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("eagle-history-card").clickable(
                            enabled = !trash, onClickLabel = tr("فتح المحادثة"), role = androidx.compose.ui.semantics.Role.Button
                        ) { onSelect(session, query.trim()) }) {
                            Column(Modifier.padding(12.dp)) {
                                if (renaming == session.id) {
                                    OutlinedTextField(newTitle, { newTitle = it }, Modifier.fillMaxWidth(), singleLine = true)
                                    Row {
                                        TextButton(onClick = {
                                            if (newTitle.isNotBlank()) change(session.id) { it.copy(title = newTitle.trim()) }
                                            renaming = null
                                        }) { Text(tr("حفظ")) }
                                        TextButton(onClick = { renaming = null }) { Text(tr("إلغاء")) }
                                    }
                                } else {
                                    Text(HistoryText.titled(session), style = MaterialTheme.typography.titleMedium)
                                    Text(historySubtitle(session), style = MaterialTheme.typography.bodySmall)
                                    HistorySearch.snippet(session, query)?.let { Text(it, Modifier.testTag("eagle-history-snippet"),
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                                    chatActions(session, projects, ChatSteps(
                                        rename = { renaming = session.id; newTitle = session.title },
                                        trash = { moveToTrash(session, !trash) }.takeIf { session.id != activeRequest },
                                        delete = { deleting = listOf(session) }), change = ::change)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("إغلاق")) } },
        dismissButton = { TextButton(onClick = { trash = !trash }) { Text(if (trash) tr("المحادثات") else tr("السلة")) } }
    )
    if (deleting.isNotEmpty()) deleteChatsDialog(deleting,
        onGone = { gone -> saveError = false; leftovers = ChatLeftovers(context).waiting(); onChanged(sessions.filterNot { chat -> gone.any { it.id == chat.id } }) },
        onFailed = { saveError = true }) { deleting = emptyList() }
}
