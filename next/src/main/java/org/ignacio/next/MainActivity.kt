package org.ignacio.next

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.launch
import org.ignacio.next.core.*
import org.ignacio.next.device.DeviceAccessService
import org.ignacio.next.gmail.GmailBridge
import org.ignacio.next.network.ApiFailure
import org.ignacio.next.network.CloudGateway
import org.ignacio.next.network.CloudResponse
import org.ignacio.next.ui.ReadableMessage
import org.ignacio.next.voice.VoiceBridge

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as IgnacioApp
        val load = runCatching { app.repository }
        setContent {
            MaterialTheme {
                if (load.isFailure) {
                    Column(Modifier.fillMaxSize().padding(18.dp)) {
                        Text("Encrypted history is unavailable", fontWeight = FontWeight.Bold)
                        Text("Existing data has not been overwritten. Do not clear app storage. " +
                            "Inspect Android Keystore and original encrypted file.")
                        Text(load.exceptionOrNull()?.javaClass?.simpleName.orEmpty())
                    }
                } else IgnacioHome(app)
            }
        }
    }
}

@Composable
private fun IgnacioHome(app: IgnacioApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val state by app.repository.changes.collectAsState()
    var activeId by remember { mutableStateOf<String?>(null) }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var background by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf("") }
    var voiceStatus by remember { mutableStateOf("Voice off") }
    var voiceLanguage by remember { mutableStateOf("ar-LB") }
    var voiceHolder by remember { mutableStateOf<VoiceBridge?>(null) }
    var showMenu by remember { mutableStateOf(false) }
    var showChats by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showPhone by remember { mutableStateOf(false) }
    var showGmail by remember { mutableStateOf(false) }
    var renameId by remember { mutableStateOf<String?>(null) }
    var renameText by remember { mutableStateOf("") }

    LaunchedEffect(state.conversations.size) {
        if (state.conversations.isEmpty()) {
            runCatching { app.repository.createConversation() }
                .onSuccess { activeId = it.id }
                .onFailure { failure ->
                    // A persistent-storage failure is displayed, never silently
                    // retried or allowed to crash the Activity's main coroutine.
                    info = "Encrypted storage initialization failed: " +
                        failure.javaClass.simpleName +
                        ". Existing app data has not been cleared."
                }
        } else if (state.conversations.none { it.id == activeId }) {
            activeId = state.conversations.first().id
        }
    }
    val chat = state.conversations.firstOrNull { it.id == activeId }
    val tasks = state.tasks.filter { it.chatId == activeId }
    val activeTask = tasks.maxByOrNull { it.updated }
    val approval = state.approvals.firstOrNull { it.chatId == activeId }
    val messages = chat?.messages.orEmpty()
    val scroller = rememberLazyListState()
    LaunchedEffect(messages.size, activeId) {
        if (messages.isNotEmpty()) scroller.animateScrollToItem(messages.lastIndex)
    }

    val voice = remember(context) {
        VoiceBridge(context,
            status = { voiceStatus = it },
            onTranscript = { spoken ->
                val target = activeId
                if (target == null || busy) info = "Complete the current request first"
                else {
                    busy = true
                    scope.launch {
                        try {
                            val response = app.engine.submit(target, spoken, WorkMode.REPLY_NOW)
                            voiceHolder?.speak(response)
                        } catch (e: Exception) {
                            info = "Voice task failed: ${e.javaClass.simpleName}"
                        } finally { busy = false }
                    }
                }
            })
    }
    LaunchedEffect(voice) { voiceHolder = voice }
    DisposableEffect(lifecycleOwner, voice) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) voice.stop()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            voice.shutdown()
        }
    }
    val micPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) voice.start(voiceLanguage)
        else info = "Microphone permission denied. Written chat remains available."
    }
    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()) { granted ->
        info = if (granted) "Private background task alerts enabled"
            else "Alerts disabled; results will still be saved in conversations"
    }
    fun submitOwnerText(command: String) {
        val cid = activeId ?: return
        if (busy || command.isBlank()) return
        busy = true
        input = ""
        scope.launch {
            try {
                app.engine.submit(cid, command,
                    if (background) WorkMode.BACKGROUND else WorkMode.REPLY_NOW)
            } catch (e: Exception) {
                info = "Request was not completed: ${e.javaClass.simpleName}"
            } finally { busy = false }
        }
    }

    val gmail = remember { GmailBridge() }
    var gmailStatus by remember { mutableStateOf("Not connected") }
    var gmailPending by remember { mutableStateOf(false) }
    val gmailResolution = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()) { response ->
        if (response.resultCode != Activity.RESULT_OK || response.data == null) {
            gmailPending = false
            gmailStatus = "Google selection cancelled or authorization not granted."
        } else {
            try {
                val auth = Identity.getAuthorizationClient(context)
                    .getAuthorizationResultFromIntent(response.data!!)
                scope.launch {
                    val result = gmail.verifyOAuth(auth.accessToken.orEmpty())
                    gmailPending = false
                    gmailStatus = if (result.success)
                        "Verified read-only account: ${result.email}" else result.message
                }
            } catch (e: Exception) {
                gmailPending = false
                gmailStatus = "Google authorization result invalid: ${e.javaClass.simpleName}"
            }
        }
    }
    fun connectGmail() {
        gmailPending = true
        gmailStatus = "Opening Google read-only authorization…"
        val request = AuthorizationRequest.builder().setRequestedScopes(
            listOf(Scope("https://www.googleapis.com/auth/gmail.readonly"))).build()
        Identity.getAuthorizationClient(context).authorize(request)
            .addOnSuccessListener { result ->
                if (result.hasResolution()) {
                    val pending = result.pendingIntent
                    if (pending == null) {
                        gmailPending = false
                        gmailStatus = "Google returned no authorization intent."
                    } else gmailResolution.launch(
                        IntentSenderRequest.Builder(pending.intentSender).build())
                } else {
                    scope.launch {
                        val verify = gmail.verifyOAuth(result.accessToken.orEmpty())
                        gmailPending = false
                        gmailStatus = if (verify.success)
                            "Verified read-only account: ${verify.email}" else verify.message
                    }
                }
            }.addOnFailureListener { failure ->
                gmailPending = false
                gmailStatus = "Google authorization unavailable: " +
                    failure.javaClass.simpleName +
                    ". Verify app package/signing SHA-1 in Google Cloud."
            }
    }

    if (approval != null) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Approve exact phone action?") },
            text = {
                Text(approval.description +
                    "\nOnly this exact action on this foreground app is approved.")
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch { info = app.engine.decide(approval.id, true) }
                }) { Text("Approve") }
            },
            dismissButton = {
                TextButton(onClick = {
                    scope.launch { info = app.engine.decide(approval.id, false) }
                }) { Text("Deny") }
            })
    }

    if (showChats) {
        AlertDialog(onDismissRequest = { showChats = false },
            title = { Text("Conversations") },
            text = {
                Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    state.conversations.sortedByDescending { it.updated }.forEach { entry ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = {
                                activeId = entry.id
                                showChats = false
                            }, modifier = Modifier.weight(1f)) {
                                Text(entry.title, maxLines = 2, textAlign = TextAlign.Start)
                            }
                            TextButton(onClick = {
                                renameId = entry.id
                                renameText = entry.title
                                showChats = false
                            }) { Text("Rename") }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    activeId = app.repository.createConversation().id
                    showChats = false
                }) { Text("New chat") }
            },
            dismissButton = { TextButton(onClick = { showChats = false }) { Text("Close") } }
        )
    }
    if (renameId != null) {
        val id = renameId.orEmpty()
        AlertDialog(onDismissRequest = { renameId = null },
            title = { Text("Rename conversation") },
            text = { OutlinedTextField(value = renameText,
                onValueChange = { renameText = it.take(80) },
                singleLine = true, label = { Text("Title") }) },
            confirmButton = { TextButton(onClick = {
                runCatching { app.repository.renameConversation(id, renameText) }
                    .onFailure { info = it.message.orEmpty() }
                renameId = null
            }, enabled = renameText.isNotBlank()) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renameId = null }) { Text("Cancel") } })
    }
    if (showPhone) {
        AlertDialog(onDismissRequest = { showPhone = false },
            title = { Text("Phone access — any installed app") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Android Accessibility service: " +
                        if (DeviceAccessService.connected()) "Connected"
                        else "Not connected")
                    Text("The service can read visible UI elements and dispatch one " +
                        "owner-requested action. Some protected screens are inaccessible.")
                    TextButton(onClick = {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }) { Text("Open Android Accessibility settings") }
                    Text("Enable Ignacio Next phone control, return here and verify " +
                        "the connection. App-private data and secure screens are not guaranteed.")
                }
            },
            confirmButton = { TextButton(onClick = {
                info = if (DeviceAccessService.connected())
                    "Phone access connected. Try 'افتح تطبيق Google Photos'."
                else "Android Accessibility is not connected."
            }) { Text("Check connection") } },
            dismissButton = { TextButton(onClick = { showPhone = false }) { Text("Close") } })
    }

    if (showGmail) {
        AlertDialog(onDismissRequest = { showGmail = false },
            title = { Text("Connect Gmail — read only") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(gmailStatus)
                    Text("Google OAuth requests gmail.readonly only. No outbound mail " +
                        "or label changes. Credentials are never embedded in the APK.")
                    Button(onClick = { connectGmail() }, enabled = !gmailPending) {
                        Text(if (gmailPending) "Connecting…" else "Connect / refresh Gmail")
                    }
                    if (gmail.connected) {
                        Text("Connected: ${gmail.email}")
                        Button(onClick = {
                            scope.launch {
                                val result = gmail.recent(10)
                                result.onSuccess { list ->
                                    val text = if (list.isEmpty()) "No recent Gmail messages."
                                    else list.joinToString("\n\n") {
                                        "From: ${it.from}\nSubject: ${it.subject}\nDate: ${it.date}"
                                    }
                                    activeId?.let { cid ->
                                        app.repository.append(cid, Message.make("assistant", text))
                                    }
                                    gmailStatus = "Read-only headers retrieved: ${list.size}"
                                }.onFailure { error ->
                                    gmailStatus = "Gmail read failed: " +
                                        error.message.orEmpty().take(150)
                                }
                            }
                        }) { Text("Read 10 recent message headers") }
                        OutlinedButton(onClick = {
                            gmail.disconnect()
                            gmailStatus = "Disconnected locally. Revoke Google grant " +
                                "separately in your Google account settings if desired."
                        }) { Text("Disconnect locally") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showGmail = false }) { Text("Close") } })
    }

    var draftProvider by remember { mutableStateOf(Provider.DEEPSEEK) }
    var draftDeepKey by remember { mutableStateOf("") }
    var draftFreeKey by remember { mutableStateOf("") }
    var draftReasoning by remember { mutableStateOf(true) }
    var settingsResult by remember { mutableStateOf("") }
    fun openSettings() {
        val settings = app.repository.snapshot().config
        draftProvider = settings.provider
        draftDeepKey = ""
        draftFreeKey = ""
        draftReasoning = settings.deepReasoning
        settingsResult = ""
        showSettings = true
    }
    if (showSettings) {
        AlertDialog(onDismissRequest = { showSettings = false },
            title = { Text("Cloud settings") },
            text = {
                Column(Modifier.heightIn(max = 410.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Manual provider selection. No automatic paid fallback.")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = draftProvider == Provider.DEEPSEEK,
                            onClick = { draftProvider = Provider.DEEPSEEK },
                            label = { Text("DeepSeek") })
                        FilterChip(selected = draftProvider == Provider.OPENROUTER_FREE,
                            onClick = { draftProvider = Provider.OPENROUTER_FREE },
                            label = { Text("OpenRouter Free") })
                    }
                    Text("Model: ${draftProvider.model}")
                    val existing = app.repository.snapshot().config
                    Text("DeepSeek key: " +
                        if (existing.deepSeekKey.isBlank()) "Not configured" else "Encrypted")
                    OutlinedTextField(value = draftDeepKey, onValueChange = { draftDeepKey = it },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true, label = { Text("Replace DeepSeek key (optional)") })
                    Text("OpenRouter key: " +
                        if (existing.openRouterKey.isBlank()) "Not configured" else "Encrypted")
                    OutlinedTextField(value = draftFreeKey, onValueChange = { draftFreeKey = it },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true, label = { Text("Replace OpenRouter key (optional)") })
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = draftReasoning, onCheckedChange = {
                            draftReasoning = it
                        })
                        Text("Enable deep reasoning for complex tasks")
                    }
                    Text("Provider call limits and billing are controlled by the provider. " +
                        "A catalog check does not prove inference.", fontSize = 12.sp)
                    OutlinedButton(onClick = {
                        scope.launch {
                            settingsResult = "Checking provider catalog…"
                            val result = CloudGateway().catalog(app.repository.snapshot().config)
                            settingsResult = when (result) {
                                is CloudResponse.Answer -> result.text
                                is CloudResponse.Error ->
                                    "${result.code}: ${result.detail}"
                            }
                        }
                    }) { Text("Check saved provider catalog") }
                    if (settingsResult.isNotBlank()) Text(settingsResult, fontSize = 13.sp)
                }
            },
            confirmButton = { TextButton(onClick = {
                val previous = app.repository.snapshot().config
                val updated = previous.copy(
                    provider = draftProvider,
                    deepSeekKey = draftDeepKey.trim().ifBlank { previous.deepSeekKey },
                    openRouterKey = draftFreeKey.trim().ifBlank { previous.openRouterKey },
                    deepReasoning = draftReasoning)
                runCatching { app.repository.saveConfig(updated) }
                    .onSuccess { showSettings = false; info = "Provider settings saved" }
                    .onFailure { settingsResult = it.javaClass.simpleName }
            }) { Text("Save settings") } },
            dismissButton = { TextButton(onClick = { showSettings = false }) { Text("Cancel") } })
    }

    Column(Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Ignacio Next", fontWeight = FontWeight.Bold, fontSize = 22.sp)
                Text(chat?.title ?: "New conversation", maxLines = 1, fontSize = 12.sp)
                Text("${state.config.provider.publicName} · ${state.config.provider.model}",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.secondary)
            }
            Box {
                TextButton(onClick = { showMenu = true }) { Text("☰", fontSize = 24.sp) }
                DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                    DropdownMenuItem(text = { Text("New conversation") }, onClick = {
                        activeId = app.repository.createConversation().id; showMenu = false
                    })
                    DropdownMenuItem(text = { Text("All conversations") }, onClick = {
                        showChats = true; showMenu = false
                    })
                    DropdownMenuItem(text = { Text("Cloud settings") }, onClick = {
                        showMenu = false; openSettings()
                    })
                    DropdownMenuItem(text = { Text("Phone access — all apps") }, onClick = {
                        showPhone = true; showMenu = false
                    })
                    DropdownMenuItem(text = { Text("Connect Gmail (read only)") }, onClick = {
                        showGmail = true; showMenu = false
                    })
                    DropdownMenuItem(text = { Text("Enable task alerts") }, onClick = {
                        showMenu = false
                        if (Build.VERSION.SDK_INT >= 33)
                            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        else info = "Notifications already available on this Android version"
                    })
                }
            }
        }
        HorizontalDivider()
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = scroller,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (messages.isEmpty()) item {
                Text("Describe your goal. For a direct device command try: " +
                    "'افتح تطبيق Google Photos'. For deep analysis, request it explicitly.",
                    fontSize = 14.sp, lineHeight = 21.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(messages, key = { it.id }) { message ->
                val owner = message.role == "user"
                Column(Modifier.fillMaxWidth(),
                    horizontalAlignment = if (owner) Alignment.End else Alignment.Start) {
                    Text(if (owner) "You" else "Ignacio",
                        fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    Surface(shape = RoundedCornerShape(14.dp),
                        color = if (owner) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth(if (owner) 0.92f else 1f)) {
                        ReadableMessage(message.text, Modifier.padding(12.dp))
                    }
                }
            }
        }
        HorizontalDivider()
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)) {
            if (activeTask != null && activeTask.state in
                setOf(TaskStatus.QUEUED, TaskStatus.RUNNING, TaskStatus.NEEDS_APPROVAL)) {
                Text("Task: ${activeTask.state.name} · ${activeTask.detail.take(70)}",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.secondary)
            }
            if (info.isNotBlank()) {
                Text(info.take(260), fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.secondary)
            }
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                FilterChip(selected = !background, onClick = { background = false },
                    label = { Text("Reply now") })
                FilterChip(selected = background, onClick = { background = true },
                    label = { Text("Background task") })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    if (ContextCompat.checkSelfPermission(context,
                        Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
                        voice.start(voiceLanguage)
                    else micPermission.launch(Manifest.permission.RECORD_AUDIO)
                }, enabled = !busy) { Text("Talk") }
                TextButton(onClick = { voice.stop() }) { Text("Stop") }
                TextButton(onClick = {
                    voiceLanguage = if (voiceLanguage == "ar-LB") "en-US" else "ar-LB"
                }) { Text(if (voiceLanguage == "ar-LB") "AR" else "EN") }
                Text(voiceStatus.take(50), fontSize = 11.sp, maxLines = 2)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(value = input, onValueChange = { input = it.take(16000) },
                    modifier = Modifier.weight(1f).heightIn(min = 55.dp, max = 125.dp),
                    placeholder = { Text("Ask Ignacio anything…") }, maxLines = 4)
                Button(onClick = { submitOwnerText(input) },
                    enabled = !busy && input.isNotBlank()) { Text("Send") }
            }
        }
    }
}
