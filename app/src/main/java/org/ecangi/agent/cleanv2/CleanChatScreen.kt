package org.ecangi.agent.cleanv2

import android.os.Bundle
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import android.net.Uri
import android.content.Intent
import android.content.Context
import android.content.ContentValues
import android.provider.Settings
import org.ecangi.agent.SovereignAccessibilityService
import org.ecangi.agent.visionaction.ApprovedTapAccessibilityService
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
import org.ecangi.agent.hybrid.ProviderHealthProbe
import org.ecangi.agent.hybrid.HybridSettings
import org.ecangi.agent.hybrid.HybridMode
import org.ecangi.agent.hybrid.CloudService
import org.ecangi.agent.hybrid.FreeEconomyPolicy
import org.ecangi.agent.hybrid.FreeEconomySettings
import org.ecangi.agent.hybrid.MeteredCloudSettings
import org.ecangi.agent.hybrid.ManualFreeProviderPolicy
import org.ecangi.agent.hybrid.MeteredCloudPolicy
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
    val chats by vm.chats.collectAsStateWithLifecycle()
    val activeChatId by vm.activeChatId.collectAsStateWithLifecycle()
    val interactionMode by vm.mode.collectAsStateWithLifecycle()
    val localStatus by vm.localModelStatus.collectAsStateWithLifecycle()
    val activeProfile by vm.profile.collectAsStateWithLifecycle()
    val pendingApproval by vm.approvals.pending.collectAsStateWithLifecycle()
    val scroll = rememberLazyListState()
    val clipboard = LocalClipboardManager.current
    var taskError by remember { mutableStateOf("") }
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val voice = remember(context) { VoiceConversationController(context) }
    var voiceLanguage by remember { mutableStateOf("ar-LB") }
    var voiceLanguageMenu by remember { mutableStateOf(false) }
    var voiceAssistantBaseline by remember { mutableIntStateOf(-1) }
    val requestVoicePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { allowed ->
        if (allowed) voice.start(voiceLanguage)
        else taskError = "Microphone permission declined; typed chat remains available."
    }
    val requestTaskNotifications = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { allowed ->
        taskError = if (allowed) "Task outcome notifications enabled."
            else "Task notifications disabled. Task results are still saved in chat."
    }
    voice.onFinalTranscript = { transcript ->
        val oldCount = state.lines.count { it.role == "assistant" }
        if (vm.submitVoiceTranscript(transcript)) {
            voiceAssistantBaseline = oldCount
        } else {
            voice.stop()
            taskError = "Complete the current draft or task before starting another voice request."
        }
    }
    DisposableEffect(voice, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) voice.stop()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            voice.shutdown()
        }
    }
    LaunchedEffect(state.lines.size, voiceAssistantBaseline) {
        if (voiceAssistantBaseline >= 0) {
            val replies = state.lines.filter { it.role == "assistant" }
            if (replies.size > voiceAssistantBaseline) {
                voiceAssistantBaseline = -1
                if (voice.active) voice.speakAnswer(replies.last().content)
            }
        }
    }
    var hybridMode by remember(context) { mutableStateOf(HybridSettings(context).mode()) }
    var selectedCloud by remember(context) { mutableStateOf(HybridSettings(context).service()) }
    var paidConsentDraft by remember(context) {
        mutableStateOf(MeteredCloudSettings(context).authorized(HybridSettings(context).service()))
    }
    var dailyLimitDraft by remember(context) {
        mutableIntStateOf(MeteredCloudSettings(context).dailyCallLimit(HybridSettings(context).service()))
    }
    var showPaidConfirm by remember { mutableStateOf(false) }
    var cloudModelDraft by remember(context) { mutableStateOf(HybridSettings(context).model()) }
    var endpointDraft by remember(context) { mutableStateOf(HybridSettings(context).endpoint()) }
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
    val scope = rememberCoroutineScope()
    val unifiedDao = remember(context) { SovereignDatabase.get(context).unifiedTasks() }
    val selectedTaskFlow = remember(unifiedDao, activeChatId) {
        unifiedDao.forChat(activeChatId.orEmpty())
    }
    val chatTasks by selectedTaskFlow.collectAsState(initial = emptyList())
    val currentTask = chatTasks.firstOrNull()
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
        cloudModelDraft = config.model(selectedCloud)
        paidConsentDraft = MeteredCloudSettings(context).authorized(selectedCloud)
        dailyLimitDraft = MeteredCloudSettings(context).dailyCallLimit(selectedCloud)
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
        val consequential = request.description.startsWith("CONSEQUENTIAL ACTION:") ||
            request.description.startsWith("Review exact proposed operation:")
        AlertDialog(
            onDismissRequest = {},
            title = { Text(if (consequential && reviewedExternalAction == request.taskId)
                "Final confirmation required" else "Approve requested action?") },
            text = {
                Column {
                    Text(request.description.take(1300),
                        style = MaterialTheme.typography.bodyMedium)
                    if (consequential) Text("External communication, financial or " +
                        "sensitive controls need a second confirmation.",
                        style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = {
                if (consequential && reviewedExternalAction != request.taskId) {
                    reviewedExternalAction = request.taskId
                } else {
                    reviewedExternalAction = null
                    scope.launch {
                        taskError = UnifiedTaskEngine.decide(context, request.taskId, true)
                    }
                }
            }) { Text(if (consequential && reviewedExternalAction != request.taskId)
                "Review and continue" else if (consequential) "Confirm" else "Approve") } },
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
                    Text("Choose AI provider — paid or manual free",
                        style = MaterialTheme.typography.titleSmall)
                    Text("DeepSeek is primary. OpenRouter Free is a manual, zero-price " +
                        "alternative with daily limits. No automatic paid fallback.",
                        style = MaterialTheme.typography.bodySmall)
                    Divider()
                    Text("Cloud provider", style = MaterialTheme.typography.titleSmall)
                    Row(Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        (listOf(CloudService.DEEPSEEK, CloudService.OPENROUTER_FREE,
                            CloudService.GEMINI, CloudService.OPENAI)).forEach { cloud ->
                            FilterChip(selected = selectedCloud == cloud,
                                onClick = {
                                    selectedCloud = cloud
                                    cloudModelDraft = HybridSettings(context).model(cloud)
                                    paidConsentDraft = if (ManualFreeProviderPolicy.allowed(cloud)) false
                                        else MeteredCloudSettings(context).authorized(cloud)
                                    dailyLimitDraft = if (ManualFreeProviderPolicy.allowed(cloud)) 50
                                        else MeteredCloudSettings(context).dailyCallLimit(cloud)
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
                            if (MeteredCloudPolicy.eligible(selectedCloud))
                                MeteredCloudSettings(context)
                                    .setAuthorization(selectedCloud, false, dailyLimitDraft)
                            paidConsentDraft = false
                            keyDraft = ""
                            settingsError = "Saved key deleted for " + selectedCloud.name
                        } catch (_: Exception) {
                            settingsError = "Could not delete the selected encrypted key."
                        }
                    }) { Text("Remove saved " + selectedCloud.name + " key") }
                    OutlinedTextField(value = cloudModelDraft,
                        onValueChange = { cloudModelDraft = it.take(96) },
                        label = { Text(if (ManualFreeProviderPolicy.allowed(selectedCloud))
                            "Free fixed model (no paid substitution)" else "Model identifier") },
                        enabled = !ManualFreeProviderPolicy.allowed(selectedCloud),
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (!ManualFreeProviderPolicy.allowed(selectedCloud)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = paidConsentDraft,
                            onCheckedChange = { paidConsentDraft = it })
                        Text("I request access to metered API calls for this provider.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Text("No local daily request cutoff. Provider HTTP 429 and " +
                        "your provider-side budget control actual availability and spend.",
                        style = MaterialTheme.typography.bodySmall)
                    Text("Calls logged today (informational): " +
                        MeteredCloudSettings(context).usedToday(selectedCloud),
                        style = MaterialTheme.typography.bodySmall)
                    Text("Set a hard spending limit with your API provider. " +
                        "Requests can incur charges based on model usage.",
                        style = MaterialTheme.typography.bodySmall)
                    }
                    if (ManualFreeProviderPolicy.allowed(selectedCloud)) {
                        Text("Free OpenRouter router: 50 attempts per UTC day on a free account. " +
                            "Requests are sent only when you select this provider. " +
                            "No automatic switching or paid model fallback.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    if (selectedCloud == CloudService.OPENAI) {
                        OutlinedTextField(
                            value = endpointDraft,
                            onValueChange = { endpointDraft = it.take(500) },
                            label = { Text("OpenAI-compatible HTTPS base URL") },
                            singleLine = true, modifier = Modifier.fillMaxWidth()
                        )
                    }
                    TextButton(onClick = {
                        scope.launch {
                            settingsError = "Checking the selected model catalog…"
                            val status = ProviderHealthProbe.inspect(context, selectedCloud)
                            settingsError = status.details
                        }
                    }) { Text("Test selected provider and model (read-only)") }
                    Text("A successful catalog check does not prove the model will accept " +
                        "a completion request or that billing is free.",
                        style = MaterialTheme.typography.bodySmall)
                    Text("Cloud requests send the prompt, selected document extracts and " +
                        "relevant saved context to the chosen provider. API keys stay in " +
                        "Android encrypted preferences; never inside the APK.",
                        style = MaterialTheme.typography.bodySmall)
                    Divider()
                    OutlinedTextField(
                        value = searxngDraft,
                        onValueChange = { searxngDraft = it.take(400) },
                        label = { Text("Custom SearXNG (optional; built-in fallback enabled)") },
                        singleLine = true, modifier = Modifier.fillMaxWidth()
                    )
                    Text("Built-in public SearXNG addresses are tried with bounded failover. " +
                        "They can refuse scripted JSON queries. Extracted pages are " +
                        "saved to encrypted Room.",
                        style = MaterialTheme.typography.bodySmall)
                    if (settingsError.isNotBlank()) {
                        Text(settingsError, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = { TextButton(onClick = {
                try {
                    require(MeteredCloudPolicy.eligible(selectedCloud) ||
                        ManualFreeProviderPolicy.allowed(selectedCloud))
                    require(HybridSettings.validModel(cloudModelDraft))
                    if (selectedCloud == CloudService.OPENAI)
                        require(HybridSettings.validEndpoint(endpointDraft))
                    if (paidConsentDraft && MeteredCloudPolicy.eligible(selectedCloud))
                        showPaidConfirm = true
                    else {
                        if (MeteredCloudPolicy.eligible(selectedCloud))
                            MeteredCloudSettings(context)
                                .setAuthorization(selectedCloud, false, dailyLimitDraft)
                        if (keyDraft.isNotBlank()) GroqKeyStore(context, selectedCloud.keyStoreId)
                            .save(keyDraft.trim())
                        val config = HybridSettings(context)
                        config.setService(selectedCloud)
                        config.setModel(selectedCloud, cloudModelDraft)
                        config.setMode(HybridMode.ONLINE)
                        if (selectedCloud == CloudService.OPENAI) config.setEndpoint(endpointDraft)
                        SearxngConfiguration(context).setEndpoint(searxngDraft)
                        keyDraft = ""
                        showSettings = false
                    }
                } catch (e: Exception) { settingsError = e.message.orEmpty().take(180) }
            }) { Text("Save settings") } },
            dismissButton = {
                TextButton(onClick = { keyDraft = ""; showSettings = false }) {
                    Text("Cancel")
                }
            }
        )
    }
    if (showPaidConfirm) {
        AlertDialog(
            onDismissRequest = { showPaidConfirm = false },
            title = { Text("Final confirmation — paid API") },
            text = { Text("Authorize metered API requests to " + selectedCloud.name +
                " / " + cloudModelDraft + "? There is NO local daily request cutoff. " +
                "The provider may bill per token. Configure an actual account-side " +
                "spending limit before authorizing. No payment or purchase is initiated here.") },
            confirmButton = { TextButton(onClick = {
                try {
                    if (keyDraft.isNotBlank()) GroqKeyStore(context, selectedCloud.keyStoreId)
                        .save(keyDraft.trim())
                    val config = HybridSettings(context)
                    config.setService(selectedCloud)
                    config.setModel(selectedCloud, cloudModelDraft)
                    config.setMode(HybridMode.ONLINE)
                    if (selectedCloud == CloudService.OPENAI) config.setEndpoint(endpointDraft)
                    SearxngConfiguration(context).setEndpoint(searxngDraft)
                    MeteredCloudSettings(context).setAuthorization(
                        selectedCloud, true, dailyLimitDraft)
                    keyDraft = ""
                    showPaidConfirm = false
                    showSettings = false
                    settingsError = ""
                } catch (e: Exception) {
                    settingsError = e.message.orEmpty().take(180)
                    showPaidConfirm = false
                }
            }) { Text("Authorize metered calls") } },
            dismissButton = { TextButton(onClick = { showPaidConfirm = false }) {
                Text("Cancel") } }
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
    var phoneAccessOpen by remember { mutableStateOf(false) }
    var screenAccessConnected by remember { mutableStateOf(
        SovereignAccessibilityService.available()) }
    var tapAccessConnected by remember { mutableStateOf(
        ApprovedTapAccessibilityService.available()) }
    var showConversations by remember { mutableStateOf(false) }
    var renameDialogId by remember { mutableStateOf<String?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    LaunchedEffect(activeChatId) {
        voice.stop()
        voiceAssistantBaseline = -1
    }
    val currentConversationTitle = chats.firstOrNull { it.id == activeChatId }
        ?.title ?: "New chat"
    if (showConversations) {
        AlertDialog(
            onDismissRequest = { showConversations = false },
            title = { Text("Conversations") },
            text = {
                Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    chats.forEach { chat ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = {
                                voice.stop()
                                vm.selectConversation(chat.id)
                                showConversations = false
                            }, modifier = Modifier.weight(1f)) {
                                Text(chat.title.take(60), maxLines = 2,
                                    textAlign = TextAlign.Start)
                            }
                            TextButton(onClick = {
                                renameDialogId = chat.id
                                renameDraft = chat.title
                                showConversations = false
                            }) { Text("Rename") }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = {
                voice.stop()
                vm.newConversation()
                showConversations = false
            }) { Text("New chat") } },
            dismissButton = { TextButton(onClick = {
                showConversations = false
            }) { Text("Close") } }
        )
    }
    if (renameDialogId != null) {
        val id = renameDialogId!!
        AlertDialog(onDismissRequest = { renameDialogId = null },
            title = { Text("Conversation title") },
            text = { OutlinedTextField(value = renameDraft,
                onValueChange = { renameDraft = it.take(80) },
                label = { Text("Title") }, singleLine = true) },
            confirmButton = { TextButton(onClick = {
                vm.renameConversation(id, renameDraft)
                renameDialogId = null
            }, enabled = renameDraft.isNotBlank()) { Text("Save") } },
            dismissButton = { TextButton(onClick = {
                renameDialogId = null
            }) { Text("Cancel") } })
    }
    if (phoneAccessOpen) {
        AlertDialog(
            onDismissRequest = { phoneAccessOpen = false },
            title = { Text("Phone access — all installed apps") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Ignacio opens apps by name, reads their visible screens and " +
                        "performs requested actions. Android requires you to enable " +
                        "the two Ignacio Accessibility services yourself.",
                        style = MaterialTheme.typography.bodyMedium)
                    Text("Screen reading: " + (if (screenAccessConnected) "Connected" else "Not connected"),
                        style = MaterialTheme.typography.bodyMedium)
                    Text("Approved taps: " + (if (tapAccessConnected) "Connected" else "Not connected"),
                        style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }) { Text("Open Android Accessibility settings") }
                    Text("Enable 'Ignacio UI tree (on-demand)' and " +
                        "'Ignacio approved single-tap (opt-in)' in Android settings. " +
                        "Return here and select Check connection. " +
                        "Some apps or protected screens restrict automation.",
                        style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = {
                screenAccessConnected = SovereignAccessibilityService.available()
                tapAccessConnected = ApprovedTapAccessibilityService.available()
                taskError = if (screenAccessConnected && tapAccessConnected)
                    "Phone access connected: read screen and approved tap available."
                else "Phone access incomplete: check both services in Android settings."
            }) { Text("Check connection") } },
            dismissButton = { TextButton(onClick = { phoneAccessOpen = false }) {
                Text("Close") } }
        )
    }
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
                        Text(currentConversationTitle.take(70),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text((if (ManualFreeProviderPolicy.allowed(selectedCloud))
                            "FREE · " else "PAID · ") + selectedCloud.name,
                            style = MaterialTheme.typography.labelSmall)
                    }
                    Box {
                        IconButton(onClick = { overflowOpen = true },
                            modifier = Modifier.size(52.dp)) {
                            Text("☰", style = MaterialTheme.typography.headlineMedium)
                        }
                        DropdownMenu(expanded = overflowOpen,
                            onDismissRequest = { overflowOpen = false }) {
                            DropdownMenuItem(text = { Text("New conversation") },
                                onClick = {
                                    overflowOpen = false
                                    voice.stop()
                                    vm.newConversation()
                                })
                            DropdownMenuItem(text = { Text("All conversations") },
                                onClick = {
                                    overflowOpen = false
                                    showConversations = true
                                })
                            DropdownMenuItem(text = { Text("Settings") },
                                onClick = { overflowOpen = false; openSettings() })
                            if (Build.VERSION.SDK_INT >= 33) {
                                DropdownMenuItem(text = { Text("Enable task alerts") },
                                    onClick = {
                                        overflowOpen = false
                                        requestTaskNotifications.launch(
                                            Manifest.permission.POST_NOTIFICATIONS)
                                    })
                            }
                            DropdownMenuItem(text = { Text("Connections and tools") },
                                onClick = { overflowOpen = false; showPluginHub = true })
                            DropdownMenuItem(text = { Text("Connect Gmail (OAuth2)") },
                                onClick = { overflowOpen = false; showGmailDialog = true })
                            DropdownMenuItem(text = { Text("Phone access — all apps") },
                                onClick = {
                                    overflowOpen = false
                                    screenAccessConnected = SovereignAccessibilityService.available()
                                    tapAccessConnected = ApprovedTapAccessibilityService.available()
                                    phoneAccessOpen = true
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
                    Row(Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = interactionMode ==
                                CleanChatViewModel.InteractionMode.REPLY_NOW,
                            onClick = {
                                vm.setMode(CleanChatViewModel.InteractionMode.REPLY_NOW)
                            }, label = { Text("Reply here") })
                        FilterChip(
                            selected = interactionMode ==
                                CleanChatViewModel.InteractionMode.BACKGROUND_TASK,
                            onClick = {
                                vm.setMode(CleanChatViewModel.InteractionMode.BACKGROUND_TASK)
                            }, label = { Text("Background task") })
                    }
                    AttachmentPreviewRow(
                        uris = state.attachmentUris,
                        enabled = !state.busy,
                        onRemove = vm::removeAttachment
                    )
                    Row(Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        TextButton(onClick = {
                            if (voice.active) {
                                voice.resume()
                            } else if (ContextCompat.checkSelfPermission(
                                    context, Manifest.permission.RECORD_AUDIO) ==
                                    PackageManager.PERMISSION_GRANTED) {
                                voice.start(voiceLanguage)
                            } else {
                                requestVoicePermission.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }, enabled = !state.busy &&
                            voice.phase != VoiceConversationController.Phase.LISTENING &&
                            voice.phase != VoiceConversationController.Phase.THINKING) {
                            Text(when (voice.phase) {
                                VoiceConversationController.Phase.SPEAKING -> "Interrupt"
                                VoiceConversationController.Phase.LISTENING -> "Listening…"
                                VoiceConversationController.Phase.THINKING -> "Working…"
                                VoiceConversationController.Phase.READY -> "Speak"
                                VoiceConversationController.Phase.OFF -> "Talk to Ignacio"
                            })
                        }
                        if (voice.active) TextButton(onClick = {
                            voice.stop()
                            voiceAssistantBaseline = -1
                        }) { Text("End") }
                        Box {
                            TextButton(onClick = { voiceLanguageMenu = true }) {
                                Text(voiceLanguage.substringBefore("-").uppercase())
                            }
                            DropdownMenu(expanded = voiceLanguageMenu,
                                onDismissRequest = { voiceLanguageMenu = false }) {
                                listOf("ar-LB", "en-US", "fr-FR").forEach { code ->
                                    DropdownMenuItem(
                                        text = { Text(code) },
                                        onClick = {
                                            voiceLanguage = code
                                            voiceLanguageMenu = false
                                            if (voice.active) {
                                                voice.stop()
                                                voiceAssistantBaseline = -1
                                                voice.start(code)
                                            }
                                        })
                                }
                            }
                        }
                    }
                    if (voice.active || voice.status != "Voice is off") {
                        Text(voice.status,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2)
                    }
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
                        Text(if (interactionMode == CleanChatViewModel.InteractionMode.BACKGROUND_TASK)
                            "Background task: " + (currentTask?.state ?: "submitting") +
                                ". You may leave; the result is saved in this chat."
                            else "Preparing your reply…",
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
                            if (user) Text(content,
                                Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    textDirection = if (rtl) TextDirection.Rtl else TextDirection.Ltr,
                                    textAlign = if (rtl) TextAlign.Right else TextAlign.Left))
                            else RichChatMessage(content)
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
