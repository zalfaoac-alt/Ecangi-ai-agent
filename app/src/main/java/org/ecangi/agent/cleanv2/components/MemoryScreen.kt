package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.ecangi.agent.iaaa.Formats
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.SourceLedger
import org.ecangi.agent.iaaa.StorageRecovery
import java.time.Instant
import org.ecangi.agent.cleanv2.offMain
import org.ecangi.agent.cleanv2.rememberMainScope

/** When Eagle read this page and how much of it, in his own way of writing dates and numbers. */
internal fun readOn(entry: SourceLedger.Entry): String = tr("قرأها Eagle: %s", Formats.formatter("MMM d, uuuu, h:mm a")
    .withZone(java.time.ZoneId.systemDefault()).format(Instant.ofEpochSecond(entry.fetchedAt))) + " · " +
    tr("عدد الأحرف: %s", Formats.show("%,d".format(java.util.Locale.US, entry.contentLength)))

/** The two views of the memory screen: what the agent remembers, and what was deleted. */
internal enum class MemoryView { ENTRIES, TRASH }

internal fun memoryTitle(view: MemoryView, entries: Int, trashed: Int): String =
    if (view == MemoryView.ENTRIES) tr("الذاكرة (%s)", entries) else tr("السلة (%s)", trashed)

/**
 * The owner sees every memory entry and deletes any of them directly (to the trash, restorable).
 * Only "Empty trash", after a confirmation, deletes for good.
 */
@Composable
fun MemoryDialog(memory: SovereignMemory, ledger: SourceLedger, onDismiss: () -> Unit) {
    var showSources by remember { mutableStateOf(false) }
    if (showSources) {
        SourceLedgerDialog(ledger, onDismiss = { showSources = false })
        return
    }
    var showLibrary by remember { mutableStateOf(false) }
    if (showLibrary) {
        libraryScreen { showLibrary = false }
        return
    }
    val scope = rememberMainScope()
    var view by remember { mutableStateOf(MemoryView.ENTRIES) }
    var entries by remember(memory) { mutableStateOf<List<SovereignMemory.Entry>>(emptyList()) }
    var trashed by remember(memory) { mutableStateOf<List<SovereignMemory.Entry>>(emptyList()) }
    var notice by remember(memory) { mutableStateOf<String?>(null) }
    var confirmEmpty by remember { mutableStateOf(false) }
    suspend fun reload() {
        try {
            entries = memory.recallAll()
            trashed = memory.trashed()
            StorageRecovery.takeNotes().takeIf { it.isNotEmpty() }?.let { notice = it.joinToString(" ") }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            notice = tr("تعذّرت قراءة الذاكرة. أغلق هذه الشاشة وافتحها من جديد.")
        }
    }
    fun act(block: suspend () -> Unit) {
        scope.launch {
            try { block(); reload() } catch (e: CancellationException) { throw e } catch (_: Exception) {
                notice = tr("لم يتم التغيير. حاول مرة أخرى.")
            }
        }
    }
    LaunchedEffect(memory) { reload() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(memoryTitle(view, entries.size, trashed.size)) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                notice?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.announced()) }
                Row {
                    TextButton(onClick = { view = MemoryView.ENTRIES }) { Text(tr("المحفوظ")) }
                    TextButton(onClick = { view = MemoryView.TRASH }) { Text(tr("السلة")) }
                    TextButton(onClick = { showLibrary = true }, modifier = Modifier.testTag("memory-library")) {
                        Text(tr("مكتبة البحوث")) }
                }
                val shown = if (view == MemoryView.ENTRIES) entries else trashed
                if (shown.isEmpty()) Text(if (view == MemoryView.ENTRIES) tr(
                    "لا شيء محفوظ هنا بعد. قل لـ Eagle: تذكّر، ثم ما تريد حفظه.") else tr("السلة فارغة."))
                else LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 340.dp)) {
                    items(shown, key = { it.id }) { entry ->
                        Column(Modifier.padding(vertical = 6.dp)) {
                            Text(entry.key, style = MaterialTheme.typography.titleSmall)
                            Text(entry.value, style = MaterialTheme.typography.bodyMedium)
                            if (view == MemoryView.ENTRIES)
                                TextButton(onClick = { act { memory.forget(entry.id) } }) { Text(tr("إلى السلة")) }
                            else TextButton(onClick = { act { memory.restore(entry.id) } }) { Text(tr("استرجاع")) }
                        }
                    }
                }
                if (view == MemoryView.TRASH && trashed.isNotEmpty())
                    TextButton(onClick = { confirmEmpty = true }) { Text(tr("إفراغ السلة نهائياً")) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("إغلاق")) } },
        dismissButton = { TextButton(onClick = { showSources = true }) { Text(tr("الصفحات التي قرأها")) } }
    )
    if (confirmEmpty) emptyForGood(trashed.size, { confirmEmpty = false }) { confirmEmpty = false
        act { memory.emptyTrash() } }
}

@Composable
private fun emptyForGood(count: Int, no: () -> Unit, yes: () -> Unit) = AlertDialog(
    onDismissRequest = no,
    title = { Text(tr("حذف ما في السلة نهائياً؟ العدد: %s", count)) },
    text = { Text(tr("لا يمكن التراجع عن هذا.")) },
    confirmButton = { TextButton(onClick = yes) { Text(tr("حذف نهائي")) } },
    dismissButton = { TextButton(onClick = no) { Text(tr("إلغاء")) } }
)

@Composable
private fun SourceLedgerDialog(ledger: SourceLedger, onDismiss: () -> Unit) {
    val scope = rememberMainScope()
    var entries by remember { mutableStateOf<List<SourceLedger.Entry>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var selected by remember { mutableStateOf<SourceLedger.Entry?>(null) }

    suspend fun reload() {
        loading = true
        error = null
        try {
            entries = offMain { ledger.list() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = tr("تعذّرت قراءة قائمة الصفحات. حاول مرة أخرى.")
        } finally {
            loading = false
        }
    }
    LaunchedEffect(Unit) { reload() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("الصفحات التي قرأها")) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                if (error != null) Text(error.orEmpty(), color = MaterialTheme.colorScheme.error, modifier =
                    Modifier.announced())
                if (loading) Text(tr("جارٍ التحميل…"))
                else if (entries.isEmpty()) Text(tr("لم يقرأ Eagle صفحة من الإنترنت بعد. ما يقرؤه يظهر هنا."))
                else LazyColumn(Modifier.heightIn(max = 340.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(entries.asReversed(), key = { it.sourceId }) { entry ->
                        Column {
                            Text(entry.url, style = MaterialTheme.typography.titleSmall)
                            Text(readOn(entry), style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { selected = entry }) { Text(tr("حذف")) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("رجوع")) } },
        dismissButton = { TextButton(onClick = { scope.launch { reload() } }, enabled = !loading, modifier =
            Modifier.why(WhyNot.first(loading to WhyNot.LOADING))) { Text(tr("تحديث")) } }
    )
    selected?.let { entry ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(tr("حذف هذه الصفحة من القائمة؟")) },
            text = { Text(entry.url) },
            confirmButton = {
                TextButton(onClick = {
                    selected = null
                    scope.launch {
                        try {
                            offMain { ledger.delete(entry.sourceId) }
                            reload()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            error = tr("لم يتم الحذف. حاول مرة أخرى.")
                        }
                    }
                }) { Text(tr("حذف")) }
            },
            dismissButton = { TextButton(onClick = { selected = null }) { Text(tr("إلغاء")) } }
        )
    }
}
