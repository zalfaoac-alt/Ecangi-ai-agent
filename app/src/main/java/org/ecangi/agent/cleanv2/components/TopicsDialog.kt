package org.ecangi.agent.cleanv2.components

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.offMain
import org.ecangi.agent.cleanv2.rememberMainScope
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.deepmemory.ThreadLedger

internal fun topicKind(kind: ThreadLedger.Kind): String = when (kind) {
    ThreadLedger.Kind.GOAL -> tr("الهدف")
    ThreadLedger.Kind.SETTLED -> tr("ما ثبت")
    ThreadLedger.Kind.DECISION -> tr("القرارات")
    ThreadLedger.Kind.CORRECTION -> tr("التصحيحات")
    ThreadLedger.Kind.OPEN -> tr("ما زال مفتوحاً")
    ThreadLedger.Kind.FAILED -> tr("جُرّب ولم ينجح")
}

/** Where a line came from, in words: the chat's title and the day, or written here. */
internal fun topicSource(line: ThreadLedger.Line, chats: Map<String, String>): String {
    val day = org.ecangi.agent.iaaa.diag.Stamp.full(maxOf(line.at, line.message))
    return if (line.chat.isEmpty()) tr("كُتب هنا · %s", day) else
        tr("من «%s» · %s", chats[line.chat] ?: tr("محادثة محذوفة"), day)
}

/** The card of every topic, to read, correct, complete or delete. */
@Composable
internal fun topicsDialog(context: Context, onDismiss: () -> Unit) {
    val scope = rememberMainScope()
    val ledger = remember(context) { ThreadLedger.of(context) }
    var cards by remember { mutableStateOf<List<ThreadLedger.Card>?>(null) }
    var chats by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var notice by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf<String?>(null) }
    suspend fun reload() {
        try {
            chats = offMain { ChatHistoryManager.loadSessions(context).associate { it.id to it.title } }
            cards = offMain { ledger.all() }.sortedByDescending { it.updated }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { notice = tr("تعذّرت قراءة المواضيع. أغلق هذه الشاشة وافتحها من جديد.") }
    }
    fun act(work: () -> Boolean) {
        scope.launch {
            try { notice = if (offMain { work() }) null else tr("لم يُحفظ التغيير") } catch (
                e: CancellationException) { throw e }
            catch (_: Exception) { notice = tr("لم يُحفظ التغيير") }
            reload()
        }
    }
    LaunchedEffect(ledger) { reload() }
    val shown = cards?.firstOrNull { it.id == open }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(topicsTitle(shown)) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                notice?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.announced()) }
                when {
                    shown != null -> topicCard(shown, chats, ledger, ::act) { open = null }
                    cards == null && notice == null -> Text(tr("جارٍ التحميل…"))
                    else -> topicList(cards.orEmpty()) { open = it }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("إغلاق")) } },
        dismissButton = { if (shown != null) TextButton(onClick = { open = null }) { Text(tr("رجوع")) } }
    )
}

@Composable
private fun topicCard(card: ThreadLedger.Card, chats: Map<String, String>, ledger: ThreadLedger,
    act: (() -> Boolean) -> Unit, closed: () -> Unit) {
    var editing by remember(card.id) { mutableStateOf<String?>(null) }
    var draft by remember(card.id) { mutableStateOf("") }
    var kind by remember(card.id) { mutableStateOf(ThreadLedger.Kind.DECISION) }
    var deleting by remember(card.id) { mutableStateOf(false) }

    @Composable
    fun writing(save: () -> Unit) {
        OutlinedTextField(draft, { draft = it }, Modifier.fillMaxWidth())
        Row {
            TextButton(onClick = save) { Text(tr("حفظ")) }
            TextButton(onClick = { editing = null }) { Text(tr("إلغاء")) }
        }
    }
    ThreadLedger.Kind.entries.forEach { k ->
        val lines = card.lines.filter { it.kind == k }
        Text(topicKind(k), style = MaterialTheme.typography.titleSmall)
        lines.forEach { line ->
            if (editing == line.id) writing { val words = draft; editing = null
                act { ledger.write(card.id, line.id, k, words) } }
            else {
                Text((if (line.done) "✓ " else "• ") + line.text)
                Text(topicSource(line, chats), style = MaterialTheme.typography.bodySmall)
                Row {
                    TextButton(onClick = { editing = line.id; draft = line.text }) { Text(tr("تعديل")) }
                    if (k == ThreadLedger.Kind.OPEN) TextButton(
                        onClick = { act { ledger.settle(card.id, line.id, !line.done) } }) {
                        Text(if (line.done) tr("أعد فتحه") else tr("انتهى")) }
                    TextButton(onClick = { act { ledger.drop(card.id, line.id) } }) { Text(tr("حذف")) }
                }
            }
        }
        if (editing == NEW && kind == k) writing { val words = draft; editing = null
            act { ledger.write(card.id, null, k, words) } }
        else TextButton(onClick = { kind = k; draft = ""; editing = NEW }) { Text(tr("أضف سطراً")) }
    }
    TextButton(onClick = { deleting = true }) { Text(tr("حذف الموضوع"), color = MaterialTheme.colorScheme.error) }
    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text(tr("حذف الموضوع")) },
        text = { Text(card.title + "\n\n" + tr("لا يمكن التراجع عن ذلك.")) },
        confirmButton = { TextButton(onClick = { deleting = false; closed(); act { ledger.delete(card.id) } }) {
            Text(tr("حذف")) } },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text(tr("إلغاء")) } }
    )
}

private const val NEW = "new"

@Composable
private fun topicList(cards: List<ThreadLedger.Card>, open: (String) -> Unit) {
    if (cards.isEmpty())
        Text(tr("لا موضوع محفوظ بعد. بعد كل حوار يكتب Eagle هنا الهدف والقرارات وما بقي مفتوحاً."))
    cards.forEach { c ->
        TextButton(onClick = { open(c.id) }, modifier = Modifier.testTag("topic-${c.id}")) {
            Text(c.title + tr(" · مفتوح: %s", c.lines.count { it.kind == ThreadLedger.Kind.OPEN && !it.done }))
        }
    }
}

private fun topicsTitle(shown: ThreadLedger.Card?): String = shown?.title ?: tr("مواضيعنا وأين وصلنا")
