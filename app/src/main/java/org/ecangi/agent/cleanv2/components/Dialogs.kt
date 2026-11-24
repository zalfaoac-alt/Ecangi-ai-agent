package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.platform.LocalContext
import org.ecangi.agent.GroqKeyStore
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import org.ecangi.agent.cleanv2.PendingToolApproval
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.SourceLedger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant

internal fun approvalTitle(tool: String): String = when (tool) {
    "forget" -> "Approve deleting memory?"
    "remember" -> "Approve saving to memory?"
    "read_web_page" -> "Approve opening this page?"
    else -> "Approve saving a file?"
}

internal fun approvalExplanation(tool: String): String = when (tool) {
    "forget" -> "These memory entries will be deleted:"
    "remember" -> "The agent wants to keep this in its long-term memory. It may come from a page or " +
        "document it read, so check that it is really yours:"
    "read_web_page" -> "This address was not written by you and did not come from a search result. " +
        "Opening it could send information to that site. Address:"
    else -> "This text will be saved as a file:"
}

/** Approve, Deny, or Deny and stop the whole request (the owner can stop at any moment). */
@Composable
fun ToolApprovalDialog(request: PendingToolApproval, onDecision: (String, Boolean) -> Unit, onStop: () -> Unit) {
    AlertDialog(
        onDismissRequest = { onDecision(request.id, false) },
        title = { Text(approvalTitle(request.tool)) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(approvalExplanation(request.tool))
                if (request.target.isNotBlank()) Text(request.target, style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(vertical = 6.dp))
                if (request.preview.isNotBlank()) Text(request.preview, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { onDecision(request.id, true) }) { Text("Approve") } },
        dismissButton = {
            Row {
                TextButton(onClick = { onDecision(request.id, false); onStop() }) { Text("Deny and stop") }
                TextButton(onClick = { onDecision(request.id, false) }) { Text("Deny") }
            }
        }
    )
}

@Composable
fun ChatSettingsDialog(
    keyPresent: Boolean,
    keyDraft: String,
    settingsError: String,
    onDraftChange: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current.applicationContext
    val geminiStore = remember(context) { GroqKeyStore(context, "gemini") }
    var geminiDraft by remember { mutableStateOf("") }
    var geminiStatus by remember { mutableStateOf("") }
    var showModules by remember { mutableStateOf(false) }
    if (showModules) { ModulesScreen(onDismiss = { showModules = false }); return }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("API keys") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(if (keyPresent) "A key is stored. Enter a replacement."
                     else "Enter your DeepSeek API key.")
                OutlinedTextField(
                    value = keyDraft,
                    onValueChange = onDraftChange,
                    label = { Text("API key") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true
                )
                if (settingsError.isNotBlank())
                    Text(settingsError, color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(12.dp))
                Text("Gemini Vision — required only for image analysis")
                OutlinedTextField(
                    value = geminiDraft,
                    onValueChange = { geminiDraft = it; geminiStatus = "" },
                    label = { Text("Gemini API key") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true
                )
                TextButton(onClick = {
                    try {
                        require(geminiDraft.isNotBlank()) { "Enter Gemini API key" }
                        val key = geminiDraft.trim()
                        geminiStore.save(key)
                        check(geminiStore.read() == key) { "Key verification failed" }
                        geminiDraft = ""
                        geminiStatus = "Gemini key saved securely"
                    } catch (e: Exception) {
                        geminiStatus = "Gemini key save failed: " + e.javaClass.simpleName
                    }
                }) { Text("Save Gemini key") }
                if (geminiStatus.isNotBlank()) Text(geminiStatus)
                Text("Images are analyzed by Gemini; descriptions are sent to DeepSeek.")
                TextButton(onClick = { showModules = true }) { Text("الوحدات / Modules") }
            }
        },
        confirmButton = { TextButton(onClick = onSave) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun MemoryDialog(memory: SovereignMemory, ledger: SourceLedger, onDismiss: () -> Unit) {
    var showSources by remember { mutableStateOf(false) }
    if (showSources) {
        SourceLedgerDialog(ledger, onDismiss = { showSources = false })
        return
    }
    var entries by remember(memory) { mutableStateOf<List<SovereignMemory.Entry>>(emptyList()) }
    var loadError by remember(memory) { mutableStateOf<String?>(null) }
    LaunchedEffect(memory) {
        try {
            entries = memory.recallAll()
        } catch (e: Exception) {
            loadError = "Could not load memory: " + e.javaClass.simpleName
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Memory") },
        text = {
            when {
                loadError != null -> Text(loadError!!)
                entries.isEmpty() -> Text("No saved entries.")
                else -> LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                    items(entries, key = { it.id }) { entry ->
                        Column(Modifier.padding(vertical = 8.dp)) {
                            Text(entry.key, style = MaterialTheme.typography.titleSmall)
                            Text(entry.value, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        dismissButton = { TextButton(onClick = { showSources = true }) { Text("Sources") } }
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
