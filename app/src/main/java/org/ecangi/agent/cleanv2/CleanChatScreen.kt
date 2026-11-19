package org.ecangi.agent.cleanv2

import android.os.Bundle
import android.net.Uri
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
import androidx.compose.foundation.verticalScroll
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
import org.ecangi.agent.hybrid.HybridSettings
import org.ecangi.agent.hybrid.HybridMode
import org.ecangi.agent.hybrid.CloudService
import org.ecangi.agent.hybrid.FreeEconomyPolicy
import org.ecangi.agent.hybrid.FreeEconomySettings
import org.ecangi.agent.web.SearxngConfiguration
import org.ecangi.agent.free.WorkflowProfile
import org.ecangi.agent.export.LocalDocumentExporter
import org.ecangi.agent.export.LocalExportFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.cognitive.SemanticCloudConsent
import org.ecangi.agent.SovereignDatabase
import org.ecangi.agent.execution.UnifiedTaskEngine
import org.ecangi.agent.gmail.GmailConnectionPanel
import org.ecangi.agent.media.DuplicateScanActivity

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
    val localStatus by vm.localModelStatus.collectAsStateWithLifecycle()
    val activeProfile by vm.profile.collectAsStateWithLifecycle()
    val pendingApproval by vm.approvals.pending.collectAsStateWithLifecycle()
    val scroll = rememberLazyListState()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    var hybridMode by remember(context) { mutableStateOf(HybridSettings(context).mode()) }
    var selectedCloud by remember(context) { mutableStateOf(HybridSettings(context).service()) }
    var freeOptInDraft by remember(context) {
        mutableStateOf(FreeEconomySettings(context).enabled(HybridSettings(context).service()))
    }
    var cloudModelDraft by remember(context) { mutableStateOf(HybridSettings(context).model()) }
    var endpointDraft by remember(context) { mutableStateOf(HybridSettings(context).endpoint()) }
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
    val modelPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) vm.importLocalModel(uri) }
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
    var showGmailDialog by remember { mutableStateOf(false) }
    var reviewedExternalAction by remember { mutableStateOf<String?>(null) }
    var showPluginHub by remember { mutableStateOf(false) }
    var toolsExpanded by remember { mutableStateOf(false) }
    var keyDraft by remember { mutableStateOf("") }
    var geminiKeyDraft by remember { mutableStateOf("") }
    var settingsError by remember { mutableStateOf("") }
    var keyConfigured by remember { mutableStateOf(false) }
    var semanticCloudAllowed by remember(context) {
        mutableStateOf(SemanticCloudConsent.enabled(context))
    }
    var searxngDraft by remember { mutableStateOf("") }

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
        val config = HybridSettings(context)
        hybridMode = config.mode()
        selectedCloud = config.service()
        cloudModelDraft = FreeEconomyPolicy.fixedFreeModel(selectedCloud)
            ?: config.model(selectedCloud)
        freeOptInDraft = FreeEconomySettings(context).enabled(selectedCloud)
        endpointDraft = config.endpoint()
        keyDraft = ""
        searxngDraft = SearxngConfiguration(context).endpoint()
        showSettings = true
    }

    LaunchedEffect(state.lines.size) {
        if (state.lines.isNotEmpty()) scroll.animateScrollToItem(state.lines.lastIndex)
    }
    if (pendingUnifiedApproval != null) {
        val request = pendingUnifiedApproval!!
        AlertDialog(
            onDismissRequest = {},
            title = { Text(if (reviewedExternalAction == request.taskId)
                "Final confirmation required" else "Review consequential action") },
            text = {
                Column {
                    Text(request.description.take(1300))
                    Text("First review this exact action, then confirm. No operation " +
                        "executes before the second confirmation.")
                }
            },
            confirmButton = { TextButton(onClick = {
                if (reviewedExternalAction != request.taskId) {
                    reviewedExternalAction = request.taskId
                } else {
                    reviewedExternalAction = null
                    scope.launch {
                        taskError = UnifiedTaskEngine.decide(context, request.taskId, true)
                    }
                }
            }) { Text(if (reviewedExternalAction == request.taskId)
                "Confirm this exact operation" else "Review and continue") } },
            dismissButton = { TextButton(onClick = {
                reviewedExternalAction = null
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
            title = { Text("Hybrid Brain & Settings") },
            text = {
                Column(Modifier.heightIn(max = 500.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Mode", style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        HybridMode.entries.forEach { choice ->
                            FilterChip(selected = hybridMode == choice,
                                onClick = { hybridMode = choice },
                                label = { Text(choice.name.lowercase().replaceFirstChar { it.uppercase() },
                                    style = MaterialTheme.typography.labelSmall) })
                        }
                    }
                    Text("Auto tries only explicitly enabled free-plan AI providers; " +
                        "if they fail, it tries other enabled free options, then local GGUF. " +
                        "Online uses no-charge cloud only; it never silently calls paid APIs. " +
                        "Offline runs GGUF without cloud tools.",
                        style = MaterialTheme.typography.bodySmall)
                    Divider()
                    Text("Cloud provider", style = MaterialTheme.typography.titleSmall)
                    Row(Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        CloudService.entries.forEach { cloud ->
                            FilterChip(selected = selectedCloud == cloud,
                                onClick = {
                                    selectedCloud = cloud
                                    cloudModelDraft = FreeEconomyPolicy.fixedFreeModel(cloud)
                                        ?: HybridSettings(context).model(cloud)
                                    freeOptInDraft = FreeEconomySettings(context).enabled(cloud)
                                    keyDraft = ""
                                },
                                label = { Text(cloud.name, style = MaterialTheme.typography.labelSmall) })
                        }
                    }
                    Text(
                        if (GroqKeyStore(context, selectedCloud.keyStoreId).read().isNotBlank())
                            "Encrypted API key is configured for " + selectedCloud.name
                        else "No API key configured for " + selectedCloud.name,
                        style = MaterialTheme.typography.labelSmall)
                    OutlinedTextField(
                        value = keyDraft,
                        onValueChange = { if (it.length <= 512) keyDraft = it },
                        label = { Text("New API key (leave blank to retain existing)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true, modifier = Modifier.fillMaxWidth()
                    )
                    TextButton(onClick = {
                        try {
                            GroqKeyStore(context, selectedCloud.keyStoreId).clear()
                            if (FreeEconomyPolicy.allowed(selectedCloud)) {
                                FreeEconomySettings(context).setEnabled(selectedCloud, false)
                                freeOptInDraft = false
                            }
                            keyDraft = ""
                            settingsError = "Saved key deleted for " + selectedCloud.name
                        } catch (_: Exception) {
                            settingsError = "Could not delete the selected encrypted key."
                        }
                    }) { Text("Remove saved " + selectedCloud.name + " key") }
                    if (FreeEconomyPolicy.allowed(selectedCloud)) {
                        Text("Free-plan model locked to: " +
                            FreeEconomyPolicy.fixedFreeModel(selectedCloud),
                            style = MaterialTheme.typography.bodySmall)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = freeOptInDraft,
                                onCheckedChange = { freeOptInDraft = it })
                            Text("I confirmed this account has an unbilled free tier " +
                                "and authorize my prompts/context to this provider.",
                                style = MaterialTheme.typography.bodySmall)
                        }
                        Text("A stored API key alone never activates AI calls. " +
                            "Free-plan selection is not a vendor-side spend limit; " +
                            "check that the provider cannot auto-charge your account. " +
                            "Other enabled free providers are used automatically on quota errors.",
                            style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text("Paid/metered provider: saved for reference only. " +
                            "Automatic API calls are BLOCKED; no paid activation is supported.",
                            style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(
                            value = cloudModelDraft,
                            onValueChange = { cloudModelDraft = it.take(96) },
                            label = { Text("Paid model identifier (not auto-invoked)") },
                            singleLine = true, modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (selectedCloud == CloudService.OPENAI) {
                        OutlinedTextField(
                            value = endpointDraft,
                            onValueChange = { endpointDraft = it.take(500) },
                            label = { Text("OpenAI-compatible HTTPS base URL") },
                            singleLine = true, modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Text("Cloud requests send the prompt, selected document extracts and " +
                        "relevant saved context to the chosen provider. API keys stay in " +
                        "Android encrypted preferences; never inside the APK.",
                        style = MaterialTheme.typography.bodySmall)
                    Divider()
                    Text("Offline llama.cpp / GGUF",
                        style = MaterialTheme.typography.titleSmall)
                    Text(localStatus, style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = {
                        modelPicker.launch(arrayOf("*/*"))
                    }) { Text("Import local .gguf model") }
                    TextButton(onClick = {
                        context.startActivity(Intent(Intent.ACTION_VIEW,
                            Uri.parse("https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF")))
                    }) { Text("Small GGUF model reference") }
                    Text("The GGUF model is selected manually, remains in private storage, " +
                        "and runs on CPU without cloud. It is not bundled with the APK.",
                        style = MaterialTheme.typography.bodySmall)
                    Divider()
                    OutlinedTextField(
                        value = searxngDraft,
                        onValueChange = { searxngDraft = it.take(400) },
                        label = { Text("Public HTTPS SearXNG URL (optional)") },
                        singleLine = true, modifier = Modifier.fillMaxWidth()
                    )
                    Text("Web search contacts public sites; only fetched page extracts are " +
                        "indexed in local encrypted Room. Offline mode performs no web searches.",
                        style = MaterialTheme.typography.bodySmall)
                    if (settingsError.isNotBlank()) {
                        Text(settingsError, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    try {
                        require(HybridSettings.validModel(cloudModelDraft)) {
                            "Enter a valid model name"
                        }
                        if (selectedCloud == CloudService.OPENAI) {
                            require(HybridSettings.validEndpoint(endpointDraft)) {
                                "Enter a public HTTPS endpoint"
                            }
                        }
                        val config = HybridSettings(context)
                        // Do not allow opting into a free route without a saved key.
                        if (freeOptInDraft && FreeEconomyPolicy.allowed(selectedCloud)) {
                            require(keyDraft.isNotBlank() ||
                                GroqKeyStore(context, selectedCloud.keyStoreId).read().isNotBlank()) {
                                "Save a provider API key before enabling its free route"
                            }
                        }
                        // Save nonsecret settings; store a new key ONLY after owner taps Save.
                        if (keyDraft.isNotBlank()) {
                            GroqKeyStore(context, selectedCloud.keyStoreId).save(keyDraft.trim())
                        }
                        config.setModel(selectedCloud, cloudModelDraft)
                        if (selectedCloud == CloudService.OPENAI) config.setEndpoint(endpointDraft)
                        if (FreeEconomyPolicy.allowed(selectedCloud)) {
                            FreeEconomySettings(context).setEnabled(selectedCloud, freeOptInDraft)
                        }
                        config.setService(selectedCloud)
                        config.setMode(hybridMode)
                        SearxngConfiguration(context).setEndpoint(searxngDraft)
                        keyDraft = ""
                        settingsError = ""
                        showSettings = false
                    } catch (e: Exception) {
                        settingsError = e.message.orEmpty().take(160)
                    }
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { keyDraft = ""; showSettings = false }) {
                    Text("Cancel")
                }
            }
        )
    }
    if (showGmailDialog) {
        GmailConnectionPanel { showGmailDialog = false }
    }
    if (showPluginHub) {
        PluginManagementHub(context) { showPluginHub = false }
        return
    }
    // The conversation is the only primary operating surface. Tools are chosen
    // from natural-language requests, not from hardcoded feature buttons.
    var overflowOpen by remember { mutableStateOf(false) }
    val taskBusy = currentTask?.state in setOf("QUEUED", "RUNNING")
    Scaffold(
        topBar = {
            Surface(tonalElevation = 2.dp) {
                Row(Modifier.fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Ignacio", style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.primary)
                        Text("AI agent", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            HybridMode.entries.forEach { choice ->
                                FilterChip(selected = hybridMode == choice,
                                    onClick = {
                                        try {
                                            HybridSettings(context).setMode(choice)
                                            hybridMode = choice
                                            taskError = ""
                                        } catch (_: Exception) {
                                            taskError = "Could not update routing mode."
                                        }
                                    },
                                    label = {
                                        Text(choice.name.lowercase().replaceFirstChar { it.uppercase() },
                                            style = MaterialTheme.typography.labelSmall)
                                    },
                                    modifier = Modifier.height(32.dp))
                            }
                        }
                    }
                    Box {
                        IconButton(onClick = { overflowOpen = true },
                            modifier = Modifier.size(52.dp)) {
                            Text("☰", style = MaterialTheme.typography.headlineMedium)
                        }
                        DropdownMenu(expanded = overflowOpen,
                            onDismissRequest = { overflowOpen = false }) {
                            DropdownMenuItem(text = { Text("Settings") },
                                onClick = { overflowOpen = false; openSettings() })
                            DropdownMenuItem(text = { Text("Connections and tools") },
                                onClick = { overflowOpen = false; showPluginHub = true })
                            DropdownMenuItem(text = { Text("Connect Gmail (OAuth2)") },
                                onClick = { overflowOpen = false; showGmailDialog = true })
                            DropdownMenuItem(text = { Text("Manage duplicate photos") },
                                onClick = {
                                    overflowOpen = false
                                    context.startActivity(Intent(context, DuplicateScanActivity::class.java))
                                })
                            DropdownMenuItem(text = { Text("Choose a folder") },
                                onClick = {
                                    overflowOpen = false
                                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                                            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                                    folderPicker.launch(intent)
                                })
                        }
                    }
                }
            }
        },
        bottomBar = {
            Surface(tonalElevation = 4.dp, shadowElevation = 2.dp) {
                Column(Modifier.fillMaxWidth().imePadding().navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (taskError.isNotBlank()) {
                        Text(taskError, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error)
                    }
                    if (state.error.isNotBlank()) {
                        Text(state.error, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error)
                    }
                    AttachmentPreviewRow(
                        uris = state.attachmentUris,
                        enabled = !state.busy,
                        onRemove = vm::removeAttachment
                    )
                    Row(Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(
                            onClick = { allFilesPicker.launch(arrayOf("*/*")) },
                            enabled = !state.busy
                        ) { Text("+", style = MaterialTheme.typography.titleLarge) }
                        OutlinedTextField(
                            value = state.input,
                            onValueChange = vm::input,
                            modifier = Modifier.weight(1f),
                            placeholder = { Text("Ask Ignacio anything…") },
                            textStyle = TextStyle(textDirection = TextDirection.Content),
                            shape = RoundedCornerShape(22.dp),
                            minLines = 1, maxLines = 5
                        )
                        Button(
                            onClick = vm::send,
                            enabled = !state.busy &&
                                (state.input.isNotBlank() || state.attachmentUris.isNotEmpty()),
                            shape = RoundedCornerShape(18.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                        ) { Text("Send") }
                    }
                    if (state.busy || taskBusy) {
                        Text("Working on your request…",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
            }
        }
    ) { padding ->
        LazyColumn(
            state = scroll,
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (state.lines.isEmpty()) {
                item {
                    Column(Modifier.fillMaxWidth().padding(vertical = 40.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("What would you like me to do?",
                            style = MaterialTheme.typography.headlineSmall)
                        Text("Describe a goal or attach a document. Ignacio will use available tools when needed and request approval before sensitive actions.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            items(state.lines) { line ->
                val user = line.role == "user"
                val content = if (user) line.content else ChatPresentation.visible(line.content)
                val rtl = isRtl(content)
                val direction = if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr
                Column(Modifier.fillMaxWidth(),
                    horizontalAlignment = if (user) Alignment.End else Alignment.Start,
                    verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(if (user) "You" else "Ignacio",
                        style = MaterialTheme.typography.labelSmall)
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = if (user) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        CompositionLocalProvider(LocalLayoutDirection provides direction) {
                            Text(content,
                                Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    textDirection = if (rtl) TextDirection.Rtl else TextDirection.Ltr,
                                    textAlign = if (rtl) TextAlign.Right else TextAlign.Left))
                        }
                    }
                    if (!user) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = {
                                clipboard.setText(AnnotatedString(content))
                            }) { Text("Copy") }
                            val filenames = Regex("""[A-Za-z0-9][A-Za-z0-9._-]{0,79}\.(?:pdf|csv|md|txt)""",
                                RegexOption.IGNORE_CASE)
                                .findAll(content).map { it.value }.distinct().take(3).toList()
                            filenames.forEach { name ->
                                val file = File(context.filesDir, "agent_outputs/" + name)
                                if (file.isFile) TextButton(onClick = { saveAs(file) }) {
                                    Text("Save file")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
