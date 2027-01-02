package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.ecangi.agent.cleanv2.offMain
import org.ecangi.agent.cleanv2.rememberMainScope
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.diag.Stamp
import org.ecangi.agent.iaaa.library.LibraryItem
import org.ecangi.agent.iaaa.library.LibraryOwed
import org.ecangi.agent.iaaa.library.LibraryRow
import org.ecangi.agent.iaaa.library.ResearchLibrary

private enum class LibraryView { ALL, TRASH, COPIES }

/** Pure: when it was made, and whether it answered all he asked. */
internal fun libraryLine(row: LibraryRow): String = Stamp.full(row.at) +
    (if (row.project.isBlank()) "" else " · " + row.project) + if (row.complete) "" else " · " + tr("لم يكتمل كله")

private class Shelf(val rows: List<LibraryRow>, val trash: List<LibraryRow>)

/** Every research Eagle did: to find, read, throw away or bring back, with its copies and its room on the phone. */
@Composable
internal fun libraryScreen(onClose: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberMainScope()
    val library = remember { ResearchLibrary.of(context) }
    var view by rememberSaveable { mutableStateOf(LibraryView.ALL) }
    var words by rememberSaveable { mutableStateOf("") }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var version by remember { mutableStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    var shelf by remember { mutableStateOf<Shelf?>(null) }
    LaunchedEffect(version, words) {
        val read = offMain { runCatching {
            Shelf(if (words.isBlank()) library.all() else library.find(words, FOUND), library.all(trash = true)) } }
        failed = read.isFailure
        read.onSuccess { shelf = it }
    }
    var owed by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(Unit) {
        owed = offMain { runCatching { LibraryOwed.of(context).run { retry(library).toList().also { seen() } } }
            .getOrDefault(emptyList()) }
        version++
    }
    fun act(work: () -> Unit) { scope.launch { failed = offMain { runCatching(work) }.isFailure; version++ } }
    AlertDialog(onDismissRequest = onClose, modifier = Modifier.testTag("eagle-library"),
        title = { Text(tr("مكتبة البحوث (%s)", shelf?.rows?.size ?: 0)) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Row {
                    TextButton(onClick = { view = LibraryView.ALL }) { Text(tr("البحوث")) }
                    TextButton(onClick = { view = LibraryView.TRASH }) { Text(tr("السلة")) }
                    TextButton(onClick = { view = LibraryView.COPIES }, modifier =
                        Modifier.testTag("library-copies")) { Text(tr("النسخ والمساحة")) }
                }
                troubles(failed, owed)
                val now = shelf
                when {
                    now == null -> Text(tr("جارٍ التحميل…"))
                    view == LibraryView.COPIES -> libraryCopies(library, now.rows) { version++ }
                    view == LibraryView.TRASH -> trashed(now.trash, { act { library.restore(setOf(it)) } }) {
                        ids -> act { library.erase(ids) } }
                    else -> {
                        OutlinedTextField(words, { words = it }, Modifier.fillMaxWidth().testTag("library-search"),
                            label = { Text(tr("ابحث في بحوثك")) }, singleLine = true)
                        if (now.rows.isEmpty()) Text(if (words.isBlank()) tr(
                            "لا بحوث هنا بعد. كل بحث يجريه Eagle يُحفظ هنا وحده.") else tr("لا شيء مطابق."))
                        else found(now.rows, { open = it }) { id -> act { library.trash(setOf(id)) } }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(tr("إغلاق")) } })
    open?.let { id -> oneResearch(library, id) { open = null } }
}

@Composable
private fun trashed(rows: List<LibraryRow>, back: (String) -> Unit, erase: (Set<String>) -> Unit) {
    var sure by remember { mutableStateOf(false) }
    if (rows.isEmpty()) { Text(tr("السلة فارغة.")); return }
    LazyColumn(Modifier.heightIn(max = 340.dp)) {
        items(rows, key = { it.id }) { row ->
            Column(Modifier.padding(vertical = 6.dp)) {
                Text(row.question.take(LINE), style = MaterialTheme.typography.titleSmall)
                TextButton(onClick = { back(row.id) }) { Text(tr("استرجاع")) }
            }
        }
    }
    TextButton(onClick = { sure = true }) { Text(tr("إفراغ السلة نهائياً")) }
    if (sure) AlertDialog(onDismissRequest = { sure = false }, title =
        { Text(tr("حذف ما في السلة نهائياً؟ العدد: %s", rows.size)) },
        text = { Text(tr("لا يمكن التراجع عن هذا.")) },
        confirmButton = { TextButton(onClick = { sure = false; erase(rows.mapTo(HashSet()) { it.id }) }) {
            Text(tr("حذف نهائي")) } },
        dismissButton = { TextButton(onClick = { sure = false }) { Text(tr("إلغاء")) } })
}

@Composable
private fun oneResearch(library: ResearchLibrary, id: String, onClose: () -> Unit) {
    val context = LocalContext.current
    var read by remember(id) { mutableStateOf<Result<LibraryItem?>?>(null) }
    LaunchedEffect(id) { read = offMain { runCatching { library.item(id) } } }
    val item = read?.getOrNull()
    AlertDialog(onDismissRequest = onClose, modifier = Modifier.testTag("eagle-library-one"),
        title = { Text(item?.question?.take(LINE).orEmpty()) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                when {
                    read == null -> Text(tr("جارٍ التحميل…"))
                    item == null -> Text(tr("تعذّر فتحه الآن"))
                    else -> {
                        Text(Stamp.full(item.at), style = MaterialTheme.typography.bodySmall)
                        if (item.report.isBlank()) Text(
                            tr("حُفظت صفحات الإنترنت فقط، لأن الجواب حمل كلاماً من بريدك أو تطبيقاتك."))
                        else RichMarkdown(item.report)
                        if (item.facts.isNotEmpty()) Text(tr("ما يستند إليه"), Modifier.asHeading(), style =
                            MaterialTheme.typography.titleSmall)
                        item.facts.forEach { Text("«${it.quote}»\n${it.url}", style =
                            MaterialTheme.typography.bodySmall) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(tr("إغلاق")) } },
        dismissButton = { if (!item?.report.isNullOrBlank()) TextButton(onClick = {
            shareText(context, item?.question + "\n\n" + item?.report) }) { Text(tr("مشاركة")) } })
}

private const val FOUND = 30
private const val LINE = 160

@Composable
private fun found(rows: List<LibraryRow>, open: (String) -> Unit, trash: (String) -> Unit) =
    LazyColumn(Modifier.heightIn(max = 360.dp)) {
        items(rows, key = { it.id }) { row ->
            Column(Modifier.padding(vertical = 6.dp)) {
                Text(row.question.take(LINE), style = MaterialTheme.typography.titleSmall)
                Text(libraryLine(row), style = MaterialTheme.typography.bodySmall)
                Row {
                    TextButton(onClick = { open(row.id) }) { Text(tr("افتح")) }
                    TextButton(onClick = { trash(row.id) }) { Text(tr("إلى السلة")) }
                }
            }
        }
    }

@Composable
private fun troubles(failed: Boolean, owed: List<String>) {
    if (failed) Text(tr("تعذّرت قراءة المكتبة أو تغييرها. حاول مرة أخرى."), Modifier.announced(),
        color = MaterialTheme.colorScheme.error)
    if (owed.isNotEmpty()) Text(tr("لم أستطع حفظ هذه في المكتبة، وأجوبتها باقية في محادثاتها: %s",
        owed.joinToString("، ") { it.take(LINE) }), Modifier.announced(), color = MaterialTheme.colorScheme.error)
}
