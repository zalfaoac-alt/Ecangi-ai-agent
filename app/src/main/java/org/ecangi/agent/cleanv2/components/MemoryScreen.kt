package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.SourceLedger
import org.ecangi.agent.iaaa.StorageRecovery
import java.time.Instant

/** The two views of the memory screen: what the agent remembers, and what was deleted. */
internal enum class MemoryView { ENTRIES, TRASH }

internal fun memoryTitle(view: MemoryView, entries: Int, trashed: Int): String =
    if (view == MemoryView.ENTRIES) "Memory ($entries)" else "Trash ($trashed)"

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
    val scope = rememberCoroutineScope()
    var view by remember { mutableStateOf(MemoryView.ENTRIES) }
    var entries by remember(memory) { mutableStateOf<List<SovereignMemory.Entry>>(emptyList()) }
    var trashed by remember(memory) { mutableStateOf<List<SovereignMemory.Entry>>(emptyList()) }
    var notice by remember(memory) { mutableStateOf<String?>(null) }
    var unavailable by remember(memory) { mutableStateOf(false) }
    var confirmEmpty by remember { mutableStateOf(false) }
    suspend fun reload() {
        try {
            val data = withContext(Dispatchers.IO) { memory.recallAll() to memory.trashed() }
            entries = data.first
            trashed = data.second
            unavailable = false
            StorageRecovery.takeNotes().takeIf { it.isNotEmpty() }?.let { notice = it.joinToString(" ") }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            unavailable = true
            notice = "Could not load memory: " + e.javaClass.simpleName
        }
    }
    fun act(block: suspend () -> Unit) {
        scope.launch {
            try { withContext(Dispatchers.IO) { block() }; reload() } catch (e: CancellationException) { throw e } catch (e: Exception) {
                notice = "Action failed: " + e.javaClass.simpleName
            }
        }
    }
    LaunchedEffect(memory) { reload() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (unavailable) "Memory unavailable" else memoryTitle(view, entries.size, trashed.size)) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                notice?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Row {
                    TextButton(onClick = { view = MemoryView.ENTRIES }) { Text("Entries") }
                    TextButton(onClick = { view = MemoryView.TRASH }) { Text("Trash") }
                }
                val shown = if (view == MemoryView.ENTRIES) entries else trashed
                if (unavailable) Text("Saved data was not loaded. An unreadable store is not an empty store.")
                else if (shown.isEmpty()) Text(if (view == MemoryView.ENTRIES) "No saved entries." else "Trash is empty.")
                else LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 340.dp)) {
                    items(shown, key = { it.id }) { entry ->
                        Column(Modifier.padding(vertical = 6.dp)) {
                            Text(entry.key, style = MaterialTheme.typography.titleSmall)
                            Text(entry.value, style = MaterialTheme.typography.bodyMedium)
                            if (view == MemoryView.ENTRIES)
                                TextButton(onClick = { act { memory.forget(entry.id) } }) { Text("Delete (to trash)") }
                            else TextButton(onClick = { act { memory.restore(entry.id) } }) { Text("Restore") }
                        }
                    }
                }
                if (!unavailable && view == MemoryView.TRASH && trashed.isNotEmpty())
                    TextButton(onClick = { confirmEmpty = true }) { Text("Empty local trash") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        dismissButton = { TextButton(onClick = { showSources = true }) { Text("Sources") } }
    )
    if (confirmEmpty) AlertDialog(
        onDismissRequest = { confirmEmpty = false },
        title = { Text("Empty " + trashed.size + " local trash entries?") },
        text = { Text("This clears the local trash and its automatic fallback. Separate backups are not changed.") },
        confirmButton = { TextButton(onClick = { confirmEmpty = false; act { memory.emptyTrash() } }) { Text("Empty local trash") } },
        dismissButton = { TextButton(onClick = { confirmEmpty = false }) { Text("Cancel") } }
    )
}

@Composable
private fun SourceLedgerDialog(ledger: SourceLedger, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<SourceLedger.Entry>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var selected by remember { mutableStateOf<SourceLedger.Entry?>(null) }

    suspend fun reload() {
        loading = true
        error = null
        try {
            entries = withContext(Dispatchers.IO) { ledger.list() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = "Could not read sources: " + e.javaClass.simpleName
        } finally {
            loading = false
        }
    }
    LaunchedEffect(Unit) { reload() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sources") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                if (error != null) Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
                if (loading) Text("Loading sources…")
                else if (entries.isEmpty()) Text("No saved sources.")
                else LazyColumn(Modifier.heightIn(max = 340.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(entries.asReversed(), key = { it.sourceId }) { entry ->
                        Column {
                            Text(entry.url, style = MaterialTheme.typography.titleSmall)
                            Text("ID: " + entry.sourceId, style = MaterialTheme.typography.bodySmall)
                            Text("Fetched: " + Instant.ofEpochSecond(entry.fetchedAt).toString())
                            Text("HTTP " + entry.httpCode + " · " + entry.contentLength + " characters")
                            Text("SHA-256: " + entry.contentHash, style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { selected = entry }) { Text("Delete source") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Back") } },
        dismissButton = { TextButton(onClick = { scope.launch { reload() } }, enabled = !loading) { Text("Refresh") } }
    )
    selected?.let { entry ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text("Delete this source?") },
            text = { Text(entry.url + "\n" + entry.sourceId) },
            confirmButton = {
                TextButton(onClick = {
                    selected = null
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { ledger.delete(entry.sourceId) }
                            reload()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = "Delete failed: " + e.javaClass.simpleName
                        }
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { selected = null }) { Text("Cancel") } }
        )
    }
}
