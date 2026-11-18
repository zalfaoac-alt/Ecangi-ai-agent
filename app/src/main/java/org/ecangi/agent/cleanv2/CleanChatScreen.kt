package org.ecangi.agent.cleanv2

import android.os.Bundle
import android.content.Intent
import android.speech.RecognizerIntent
import android.content.Context
import android.content.ContentValues
import android.provider.MediaStore
import android.os.Environment
import android.os.Build
import java.io.File
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.IgnacioTheme
import org.ecangi.agent.cognitive.AuthorizedFolderBridge
import org.ecangi.agent.free.WorkflowProfile
import org.ecangi.agent.export.LocalDocumentExporter
import org.ecangi.agent.export.LocalExportFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.cognitive.SemanticCloudConsent
import org.ecangi.agent.SovereignDatabase
import org.ecangi.agent.execution.UnifiedTaskEngine

class CleanChatActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { IgnacioTheme { CleanChatScreen() } }
    }
}

/** Export an existing private text file into the public Downloads collection. */
private fun exportSavedFile(context: Context, filename: String): Boolean {
    if (!Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,79}\\.txt").matches(filename)) return false
    val root = File(context.filesDir, "agent_outputs").canonicalFile
    val source = File(root, filename).canonicalFile
    if (source.parentFile != root || !source.isFile) return false
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Downloads.DISPLAY_NAME, filename)
        put(MediaStore.Downloads.MIME_TYPE, "text/plain")
        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Ignacio")
        put(MediaStore.Downloads.IS_PENDING, 1)
    }
    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
    return try {
        val stream = resolver.openOutputStream(uri) ?: error("Cannot open download destination")
        stream.use { output -> source.inputStream().use { it.copyTo(output) } }
        resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        true
    } catch (e: Exception) {
        resolver.delete(uri, null, null)
        false
    }
}

private fun isRtl(text: String): Boolean {
    val first = text.firstOrNull { Character.isLetter(it) } ?: return false
    return Character.UnicodeBlock.of(first) in setOf(
        Character.UnicodeBlock.ARABIC,
        Character.UnicodeBlock.ARABIC_PRESENTATION_FORMS_A,
        Character.UnicodeBlock.ARABIC_PRESENTATION_FORMS_B,
        Character.UnicodeBlock.ARABIC_SUPPLEMENT
    )
}

@Composable
fun CleanChatScreen(vm: CleanChatViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val activeProfile by vm.profile.collectAsStateWithLifecycle()
    val pendingApproval by vm.approvals.pending.collectAsStateWithLifecycle()
    val scroll = rememberLazyListState()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    var taskError by remember { mutableStateOf("") }
    var exportFile by remember { mutableStateOf<File?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = if (result.resultCode == android.app.Activity.RESULT_OK) result.data?.data else null
        if (uri != null) {
            try {
                val file = exportFile ?: error("No file selected")
                context.contentResolver.openOutputStream(uri)?.use { output ->
                    file.inputStream().use { it.copyTo(output) }
                } ?: error("Export destination unavailable")
                taskError = "Saved to selected Android location: ${file.name}"
            } catch (e: Exception) { taskError = "Export failed: ${e.javaClass.simpleName}" }
        }
        exportFile = null
    }

    fun saveAs(file: File) {
        val mime = when (file.extension.lowercase()) {
            "pdf" -> "application/pdf"
            "csv" -> "text/csv"
            "md" -> "text/markdown"
            else -> "text/plain"
        }
        exportFile = file
        exportLauncher.launch(Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(mime)
            .putExtra(Intent.EXTRA_TITLE, file.name))
    }
    val pdfPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.attachPdf(uri)
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.attachImage(uri)
    }
    val allFilesPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { documents ->
        if (documents.isNotEmpty()) {
            vm.attachDocuments(documents)
            taskError = if (documents.size > 4)
                "Four documents selected for this message; choose the next batch separately."
                else ""
        }
    }
    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri = result.data?.data
        if (result.resultCode == android.app.Activity.RESULT_OK && uri != null) {
            try {
                AuthorizedFolderBridge(context).persistPickedTree(uri, result.data?.flags ?: 0)
                taskError = "Folder authorized. You may ask Ignacio to list or create folders within it."
            } catch (e: Exception) {
                taskError = "Folder authorization failed: ${e.javaClass.simpleName}"
            }
        } else {
            taskError = "Folder selection cancelled"
        }
    }
    val voiceLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val recognized = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull().orEmpty().take(2000)
            if (recognized.isNotBlank()) vm.input(recognized)
        }
    }
    val scope = rememberCoroutineScope()
    val unifiedDao = remember(context) { SovereignDatabase.get(context).unifiedTasks() }
    val currentTask by remember(unifiedDao) { unifiedDao.latest() }
        .collectAsState(initial = null)
    val pendingUnifiedApproval by remember(unifiedDao) { unifiedDao.pending() }
        .collectAsState(initial = null)
    val keyStore = remember(context) { GroqKeyStore(context, "deepseek") }
    val geminiKeyStore = remember(context) { GroqKeyStore(context, "gemini") }
    var showSettings by remember { mutableStateOf(false) }
    var showPluginHub by remember { mutableStateOf(false) }
    var toolsExpanded by remember { mutableStateOf(false) }
    var keyDraft by remember { mutableStateOf("") }
    var geminiKeyDraft by remember { mutableStateOf("") }
    var settingsError by remember { mutableStateOf("") }
    var keyConfigured by remember { mutableStateOf(false) }
    var semanticCloudAllowed by remember(context) {
        mutableStateOf(SemanticCloudConsent.enabled(context))
    }

    fun exportLatest(format: LocalExportFormat) {
        val answer = state.lines.lastOrNull { it.role == "assistant" }?.content.orEmpty()
        if (answer.isBlank()) {
            taskError = "No assistant output available to export."
            return
        }
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    LocalDocumentExporter.save(context, format, "ignacio-response", answer)
                }
                saveAs(file)
            } catch (e: Exception) {
                taskError = "Document generation failed: ${e.javaClass.simpleName}"
            }
        }
    }

    fun openSettings() {
        settingsError = ""
        try {
            keyConfigured = keyStore.read().isNotBlank()
            keyDraft = ""
            geminiKeyDraft = ""
        } catch (e: Exception) {
            settingsError = "Unable to read secure key storage: ${e.javaClass.simpleName}"
        }
        showSettings = true
    }

    LaunchedEffect(state.lines.size, state.busy) {
        if (state.lines.isNotEmpty() || state.busy) {
            scroll.animateScrollToItem(if (state.busy) state.lines.size.coerceAtLeast(1).let { if (state.lines.isEmpty()) 1 else it } else state.lines.lastIndex)
        }
    }
    if (pendingUnifiedApproval != null) {
        val request = pendingUnifiedApproval!!
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Approve background action?") },
            text = {
                Column {
                    Text("Task: " + request.taskId)
                    Text(request.description.take(1000))
                    Text("Only this exact proposed operation will execute if approved.")
                }
            },
            confirmButton = { TextButton(onClick = {
                scope.launch {
                    taskError = UnifiedTaskEngine.decide(context, request.taskId, true)
                }
            }) { Text("Approve this action") } },
            dismissButton = { TextButton(onClick = {
                scope.launch {
                    taskError = UnifiedTaskEngine.decide(context, request.taskId, false)
                }
            }) { Text("Deny") } }
        )
    }
    if (pendingApproval != null) {
        val request = pendingApproval!!
        AlertDialog(onDismissRequest = { vm.decideApproval(request.id, false) },
            title = { Text(when (request.tool) { "delete_saved_file" -> "Approve permanent deletion?"; "save_to_file" -> "Approve file save?"; else -> "Approve plugin access?" }) },
            text = { Column { Text("Filename: ${request.filename}"); Text(request.preview) } },
            confirmButton = { TextButton(onClick = { vm.decideApproval(request.id, true) }) { Text("Approve") } },
            dismissButton = { TextButton(onClick = { vm.decideApproval(request.id, false) }) { Text("Deny") } })
    }
    if (showSettings) {
        AlertDialog(
            onDismissRequest = { showSettings = false },
            title = { Text("DeepSeek API settings") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (keyConfigured) "A key is saved securely. Enter a new key to replace it."
                        else "Enter your DeepSeek API key.")
                    OutlinedTextField(
                        value = keyDraft,
                        onValueChange = { keyDraft = it },
                        label = { Text("DeepSeek API key") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = geminiKeyDraft,
                        onValueChange = { geminiKeyDraft = it },
                        label = { Text("Gemini Vision API key (optional)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = semanticCloudAllowed, onCheckedChange = { checked ->
                            try {
                                SemanticCloudConsent.setEnabled(context, checked)
                                semanticCloudAllowed = checked
                                settingsError = ""
                            } catch (e: Exception) {
                                settingsError = "Could not update semantic privacy consent"
                            }
                        })
                        Text("Enable Gemini semantic memory (sends approved facts and search queries to Google for embeddings; vectors stored locally)")
                    }
                    if (settingsError.isNotBlank()) {
                        Text(settingsError, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val value = keyDraft.trim()
                    if (value.isBlank() && geminiKeyDraft.isBlank()) {
                        settingsError = "Enter a key before saving."
                    } else {
                        try {
                            if (value.isNotBlank()) {
                                keyStore.save(value)
                                check(keyStore.read() == value) { "Key verification failed" }
                            }
                            if (geminiKeyDraft.isNotBlank()) {
                                geminiKeyStore.save(geminiKeyDraft.trim())
                                check(geminiKeyStore.read() == geminiKeyDraft.trim()) { "Gemini key verification failed" }
                            }
                            keyConfigured = true
                            keyDraft = ""
                            settingsError = ""
                            showSettings = false
                        } catch (e: Exception) {
                            settingsError = "Could not save key: ${e.javaClass.simpleName}"
                        }
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showSettings = false }) { Text("Cancel") } }
        )
    }
    if (showPluginHub) {
        PluginManagementHub(context) { showPluginHub = false }
        return
    }
    Scaffold(
        topBar = {
            Surface(tonalElevation = 4.dp, shadowElevation = 2.dp) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("IGNACIO", style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.primary)
                            Text("Sovereign AI Agent  •  Android",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { showPluginHub = true }) { Text("Tools") }
                        TextButton(onClick = ::openSettings) { Text("Settings") }
                    }
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        WorkflowProfile.entries.forEach { profile ->
                            FilterChip(
                                selected = activeProfile == profile,
                                onClick = { vm.chooseProfile(profile) },
                                enabled = !state.busy,
                                label = { Text(profile.label) }
                            )
                        }
                    }
                }
            }
        },
        bottomBar = {
            Surface(tonalElevation = 6.dp, shadowElevation = 4.dp) {
                Column(Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    if (currentTask != null) {
                        Surface(color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(14.dp)) {
                            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                                Text("Task ${currentTask?.id?.take(8)}  •  ${currentTask?.state}",
                                    style = MaterialTheme.typography.labelSmall)
                                if (currentTask?.state in setOf("QUEUED", "RUNNING")) {
                                    LinearProgressIndicator(Modifier.fillMaxWidth())
                                } else {
                                    Text(currentTask?.result.orEmpty().take(700),
                                        style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    if (taskError.isNotBlank()) Text(taskError, color = MaterialTheme.colorScheme.error)
                    val outputs = File(context.filesDir, "agent_outputs").listFiles()
                        ?.filter { it.isFile && it.extension.lowercase() in setOf("txt", "md", "csv", "pdf") } ?: emptyList()
                    outputs.takeLast(3).forEach { file ->
                        TextButton(onClick = { saveAs(file) }) {
                            Text("Export ${file.name}")
                        }
                    }
                    if (state.busy) {
                        Text("Processing request • keep Ignacio open for this exchange",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    if (state.error.isNotBlank()) {
                        Text(state.error, color = MaterialTheme.colorScheme.error)
                    }
                    if (state.attachmentUri != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${state.attachmentUris.size.coerceAtLeast(1)} file(s) selected (up to 4). Extraction begins after Send; readable contents may reach your configured AI provider, and excerpts may be indexed locally. Unknown binaries are metadata-only.", modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
                            TextButton(onClick = vm::clearAttachment) { Text("Remove") }
                        }
                    }
                    // Keep the composer full-width on narrow Android screens.
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = state.input,
                            onValueChange = vm::input,
                            modifier = Modifier.weight(1f),
                            placeholder = { Text("Message / رسالة") },
                            textStyle = TextStyle(textDirection = TextDirection.Content),
                            shape = RoundedCornerShape(22.dp),
                            minLines = 1,
                            maxLines = 5
                        )
                        Button(
                            onClick = vm::send,
                            enabled = !state.busy &&
                                (state.input.isNotBlank() || state.attachmentUri != null),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            shape = RoundedCornerShape(18.dp)
                        ) { Text("Send") }
                    }
                    // Compact adaptive action rail. Advanced controls are opt-in on narrow screens.
                    Row(Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(
                            onClick = { allFilesPicker.launch(arrayOf("*/*")) },
                            enabled = !state.busy,
                            shape = RoundedCornerShape(16.dp)
                        ) { Text("Attach files") }
                        OutlinedButton(
                            onClick = {
                                vm.input("Research this topic using live public web sources and cite inspected URLs: " +
                                    state.input.ifBlank { "[Enter a research topic here]" })
                            },
                            enabled = !state.busy,
                            shape = RoundedCornerShape(16.dp)
                        ) { Text("Research") }
                        TextButton(onClick = { toolsExpanded = !toolsExpanded }) {
                            Text(if (toolsExpanded) "Less" else "More")
                        }
                    }
                    if (toolsExpanded) {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            AssistChip(onClick = vm::freeWebSearch,
                                label = { Text("Free web") }, enabled = !state.busy)
                            AssistChip(onClick = vm::runOfflineOcr,
                                label = { Text("OCR offline") },
                                enabled = !state.busy && state.attachmentUri != null)
                            AssistChip(onClick = { exportLatest(LocalExportFormat.PDF) },
                                label = { Text("Export PDF") }, enabled = !state.busy)
                            AssistChip(onClick = { exportLatest(LocalExportFormat.CSV) },
                                label = { Text("Export CSV") }, enabled = !state.busy)
                            AssistChip(onClick = { exportLatest(LocalExportFormat.MARKDOWN) },
                                label = { Text("Export MD") }, enabled = !state.busy)
                            AssistChip(onClick = {
                                context.startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            }, label = { Text("Enable UI tree") }, enabled = !state.busy)
                            AssistChip(onClick = {
                                vm.input("After asking for my explicit approval, read the current Android screen's accessibility node tree using read_active_screen_tree. Describe visible controls only. Do not tap, type, or modify anything.")
                            }, label = { Text("Read UI tree") }, enabled = !state.busy)
                            AssistChip(onClick = { pdfPicker.launch(arrayOf("application/pdf")) },
                                label = { Text("PDF") }, enabled = !state.busy)
                            AssistChip(onClick = { imagePicker.launch(arrayOf("image/*")) },
                                label = { Text("Image") }, enabled = !state.busy)
                            AssistChip(onClick = {
                                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                                folderPicker.launch(intent)
                            }, label = { Text("Folder access") }, enabled = !state.busy)
                            AssistChip(onClick = {
                                context.startActivity(Intent(context,
                                    org.ecangi.agent.visionaction.VisionActionActivity::class.java))
                            }, label = { Text("Screen") })
                            AssistChip(onClick = {
                                context.startActivity(Intent(context,
                                    org.ecangi.agent.media.DuplicateScanActivity::class.java))
                            }, label = { Text("Photos") })
                            AssistChip(onClick = {
                                runCatching {
                                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                            RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                        .putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to Ignacio")
                                    voiceLauncher.launch(intent)
                                }.onFailure { taskError = "Speech recognition unavailable" }
                            }, label = { Text("Voice") }, enabled = !state.busy)
                        }
                    }
                }
            }
        }
    ) { padding ->
        LazyColumn(
            state = scroll,
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (state.lines.isEmpty()) item {
                Column(Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Your personal Android agent",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.primary)
                    Text("Ask for research, review selected files, inspect an authorized folder or use the Screen assistant. Sensitive actions always require your approval.",
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
            items(state.lines) { line ->
                val user = line.role == "user"
                val rtl = isRtl(line.content)
                val direction = if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr
                Column(Modifier.fillMaxWidth(),
                    horizontalAlignment = if (user) Alignment.End else Alignment.Start) {
                    Text(if (user) "You" else "Ignacio",
                        style = MaterialTheme.typography.labelMedium)
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = if (user) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        CompositionLocalProvider(LocalLayoutDirection provides direction) {
                            Text(line.content,
                                Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    textDirection = if (rtl) TextDirection.Rtl else TextDirection.Ltr,
                                    textAlign = if (rtl) TextAlign.Right else TextAlign.Left
                                ))
                        }
                    }
                    if (!user) {
                        val savedNames = Regex("""[A-Za-z0-9][A-Za-z0-9._-]{0,79}\.txt""")
                            .findAll(line.content).map { it.value }.distinct().toList()
                        savedNames.filter { File(context.filesDir, "agent_outputs/$it").isFile }.forEach { filename ->
                            TextButton(onClick = {
                                taskError = if (exportSavedFile(context, filename))
                                    "Exported to Downloads/Ignacio/$filename" else "Export failed: $filename"
                            }) { Text("Export $filename to Downloads") }
                        }
                        TextButton(onClick = { clipboard.setText(AnnotatedString(line.content)) }) {
                            Text("Copy")
                        }
                    }
                }
            }
            if (state.busy) item {
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text("Thinking… / جاري التفكير…", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
