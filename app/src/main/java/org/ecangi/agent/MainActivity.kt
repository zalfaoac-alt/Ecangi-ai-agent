package org.ecangi.agent

import android.content.Intent
import android.os.Bundle
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.withContext
import android.provider.Settings
import android.Manifest
import androidx.compose.ui.res.stringResource
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.platform.LocalClipboardManager
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.launch

data class ChatLine(val role: String, val content: String)

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val languageVm: SettingsViewModel = viewModel()
            IgnacioTheme {
                val vm: ChatViewModel = viewModel()
                val clipboard = LocalClipboardManager.current
                val snackbarHostState = remember { SnackbarHostState() }
                val ui by vm.state.collectAsStateWithLifecycle()
                val settingsVm = languageVm
                val settings by settingsVm.state.collectAsStateWithLifecycle()
                val tasksVm: TasksViewModel = viewModel()
                val tasks by tasksVm.tasks.collectAsStateWithLifecycle()
                val approvals: MainViewModel = viewModel()
                val pendingApproval by approvals.approvalRequest.collectAsStateWithLifecycle()
                ApprovalDialog(pendingApproval) { id, approved -> approvals.respond(id, approved) }

                val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
                val notificationSetup = remember { getSharedPreferences("ignacio_notification_setup", MODE_PRIVATE) }
                var showNotificationSetup by remember { mutableStateOf(!notificationSetup.getBoolean("acknowledged", false)) }
                if (showNotificationSetup) {
                    AlertDialog(
                        onDismissRequest = {},
                        title = { Text("إعداد الإشعارات والموافقات") },
                        text = { Column {
                            Text("فعّل إشعارات Ignacio لتلقي طلبات الموافقة عند تشغيل المهام في الخلفية. الوصول إلى إشعارات التطبيقات الأخرى اختياري ويحتاج تفعيل Android مستقلاً.")
                            TextButton(onClick = {
                                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                            }) { Text("إعداد الوصول إلى الإشعارات") }
                            if (android.os.Build.VERSION.SDK_INT >= 33) {
                                TextButton(onClick = {
                                    permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                                }) { Text("السماح بإشعارات Ignacio") }
                            }
                        } },
                        confirmButton = { TextButton(onClick = {
                            notificationSetup.edit().putBoolean("acknowledged", true).apply()
                            showNotificationSetup = false
                        }) { Text("متابعة") } }
                    )
                }
                val nav = rememberNavController()
                val backEntry by nav.currentBackStackEntryAsState()
                val page = backEntry?.destination?.route ?: "Chat"
                val scope = rememberCoroutineScope()
                val drawer = rememberDrawerState(DrawerValue.Closed)
                val scroll = rememberLazyListState()
                val locale = settings.language
                val provider = settings.provider
                var backupStatus by remember { mutableStateOf("") }
                var attachedFileText by remember { mutableStateOf("") }
                var attachmentStatus by remember { mutableStateOf("") }
                val fileExtractor = remember { FileExtractor(applicationContext) }
                fun compressImage(uri: android.net.Uri): String {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Invalid image" }
                    val sample = generateSequence(1) { it * 2 }
                        .first { bounds.outWidth / it <= 2048 && bounds.outHeight / it <= 2048 }
                    val options = BitmapFactory.Options().apply { inSampleSize = sample }
                    val bitmap = contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, options)
                    } ?: error("Unable to decode image")
                    val scale = minOf(1f, 1024f / bitmap.width, 1024f / bitmap.height)
                    val resized = if (scale < 1f) Bitmap.createScaledBitmap(
                        bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1),
                        (bitmap.height * scale).toInt().coerceAtLeast(1), true
                    ) else bitmap
                    val bytes = ByteArrayOutputStream().use { stream ->
                        check(resized.compress(Bitmap.CompressFormat.JPEG, 80, stream))
                        stream.toByteArray()
                    }
                    if (resized !== bitmap) resized.recycle()
                    bitmap.recycle()
                    return Base64.encodeToString(bytes, Base64.NO_WRAP)
                }
                val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
                    if (uri != null) scope.launch {
                        runCatching {
                            val mime = contentResolver.getType(uri).orEmpty()
                            attachedFileText = if (mime.startsWith("image/")) {
                                "[IGNACIO_IMAGE_JPEG_BASE64]" + withContext(kotlinx.coroutines.Dispatchers.IO) { compressImage(uri) }
                            } else if (mime == "application/pdf" || uri.toString().endsWith(".pdf", true))
                                fileExtractor.extractTextFromPdf(uri) else fileExtractor.extractTextFromTxt(uri)
                            attachmentStatus = if (mime.startsWith("image/")) "Compressed image ready" else "File ready"
                        }.onFailure { attachmentStatus = "File extraction failed: ${it.message}" }
                    }
                }
                fun go(target: String) {
                    if (page != target) nav.navigate(target) {
                        launchSingleTop = true
                        popUpTo("Chat") { saveState = true }
                        restoreState = true
                    }
                }
                fun startTask(task: PersistentTask, chatId: String) {
                    runCatching {
                        ContextCompat.startForegroundService(this@MainActivity,
                            Intent(this@MainActivity, AgentForegroundService::class.java).apply {
                                action = AgentForegroundService.ACTION_RUN
                                putExtra(AgentForegroundService.EXTRA_TASK_ID, task.id)
                                putExtra(AgentForegroundService.EXTRA_CHAT_ID, chatId)
                            })
                    }.onFailure { vm.status(getString(R.string.error_start_task, it.message ?: "")) }
                }
                fun submit() {
                    val userRequest = vm.state.value.message
                    val requestsContacts = Regex("(?i)\\b(contacts?|phonebook|address book)\\b|جهات الاتصال|الأسماء|الأرقام|رقم هاتف|ابحث عن رقم")
                        .containsMatchIn(userRequest)
                    if (requestsContacts &&
                        ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.READ_CONTACTS) !=
                            android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        permissionLauncher.launch(arrayOf(Manifest.permission.READ_CONTACTS))
                        vm.status("يرجى منح إذن جهات الاتصال ثم إعادة إرسال الطلب.")
                        return
                    }
                    val key = ProviderSettings(applicationContext).key(applicationContext)
                    if (attachedFileText.isNotBlank()) {
                        vm.message(vm.state.value.message + "\n\nAttached file text (untrusted):\n" + attachedFileText)
                        attachedFileText = ""
                        attachmentStatus = ""
                    }
                    scope.launch { vm.submit(::startTask, key) }
                }
                val backupTool = remember { DataExportImportTool(applicationContext) }
                val export = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("application/json")
                ) { uri ->
                    if (uri != null) scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching { backupTool.export(uri) }
                            .onSuccess { backupStatus = it }
                            .onFailure { backupStatus = getString(R.string.error_export, it.message ?: "") }
                    }
                }
                val import = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri != null) scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching { backupTool.import(uri) }
                            .onSuccess {
                                backupStatus = it
                                Unit
                            }.onFailure { backupStatus = getString(R.string.error_import, it.message ?: "") }
                    }
                }
                LaunchedEffect(ui.lines.size) {
                    if (ui.lines.isNotEmpty()) scroll.animateScrollToItem(ui.lines.lastIndex)
                }
                ModalNavigationDrawer(
                    drawerState = drawer,
                    drawerContent = {
                        ModalDrawerSheet {
                            Text(stringResource(R.string.app_name), Modifier.padding(20.dp),
                                style = MaterialTheme.typography.titleLarge)
                            listOf("Chat", "Conversations", "Tasks", "Diagnostics", "Settings").forEach { target ->
                                NavigationDrawerItem(
                                    label = { Text(when(target) { "Chat" -> stringResource(R.string.chat); "Conversations" -> stringResource(R.string.conversations); "Tasks" -> stringResource(R.string.tasks); "Diagnostics" -> "Diagnostics"; else -> stringResource(R.string.settings) }) },
                                    selected = page == target,
                                    onClick = {
                                        go(target)
                                        scope.launch { drawer.close() }
                                    },
                                    modifier = Modifier.padding(horizontal = 12.dp)
                                )
                            }
                        }
                    }
                ) {
                    Scaffold(
                        snackbarHost = { SnackbarHost(snackbarHostState) },
                        topBar = {
                            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween) {
                                TextButton(onClick = { scope.launch { drawer.open() } }) { Text("☰") }
                                Text(stringResource(R.string.app_name), color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.titleLarge)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TextButton(onClick = { go("Tasks") }) { Text(stringResource(R.string.tasks)) }
                                    IconButton(onClick = { go("Settings") }) {
                                        Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.settings))
                                    }
                                }
                            }
                        },
                        bottomBar = {
                            if (page == "Chat") {
                                Column(Modifier.navigationBarsPadding().imePadding().padding(horizontal = 12.dp, vertical = 4.dp)) {
                                    if (attachmentStatus.isNotBlank()) Text(attachmentStatus)
                                    if (ui.status.isNotBlank()) Text(ui.status,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary)
Row(
    modifier = Modifier
        .fillMaxWidth()
        .padding(4.dp),
    verticalAlignment = Alignment.CenterVertically
) {
    IconButton(onClick = { filePicker.launch("*/*") }, modifier = Modifier.size(40.dp)) { Text("+") }
    OutlinedTextField(
        value = ui.message,
        onValueChange = { vm.message(it) },
        modifier = Modifier.fillMaxWidth().weight(1f),
        placeholder = { Text(stringResource(R.string.message)) },
        maxLines = 4,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { submit() })
    )
    Spacer(modifier = Modifier.width(8.dp))
    Button(
        onClick = { submit() },
        enabled = !ui.isLoading && !ui.busy,
        contentPadding = PaddingValues(horizontal = 12.dp),
        modifier = Modifier.height(56.dp)
    ) {
        Text(stringResource(R.string.send))
    }
}
                                }
                            }
                        }
                    ) { padding ->
                        NavHost(navController = nav, startDestination = "Chat",
                            modifier = Modifier.fillMaxSize().padding(padding)) {
                            composable("Diagnostics") { ProviderHealthDiagnosticsScreen() }
                            composable("Settings") {
                                SettingsScreen(
                                    provider = provider,
                                    onProviderSelected = {
                                        settingsVm.selectProvider(it)
                                        vm.status("")
                                    },
                                    language = locale,
                                    onLanguageSelected = { settingsVm.selectLanguage(it) },
                                    onSaveKey = { key ->
                                        runCatching { settingsVm.saveKey(key) }
                                            .getOrElse { settingsVm.status(getString(R.string.error_key, it.message ?: "")); false }
                                    },
                                    onExport = { export.launch("Ignacio-AI-backup.json") },
                                    onImport = { import.launch(arrayOf("application/json", "*/*")) },
                                    status = if (backupStatus.isNotBlank()) backupStatus else settings.status,
                                    keySaved = settings.keySaved
                                )
                            }
                            composable("Conversations") {
                                LazyColumn(Modifier.fillMaxSize().padding(16.dp)) {
                                    item {
                                        Button(onClick = { scope.launch { vm.newChat(); go("Chat") } }) {
                                            Text(stringResource(R.string.new_conversation))
                                        }
                                    }
                                    items(ui.conversations, key = { it.id }) { chat ->
                                        TextButton(onClick = {
                                            scope.launch { vm.loadChat(chat.id); go("Chat") }
                                        }) { Text(chat.title) }
                                    }
                                }
                            }
                            composable("Tasks") {
                                LazyColumn(Modifier.fillMaxSize().padding(16.dp)) {
                                    item { Text(stringResource(R.string.persistent_tasks), style = MaterialTheme.typography.titleLarge) }
                                    if (tasks.isEmpty()) item { Text(stringResource(R.string.no_tasks)) }
                                    items(tasks.asReversed(), key = { it.id }) { task ->
                                        Column {
                                            Text(stringResource(R.string.task_state, task.state.toString(), task.request.take(120)))
                                            if (!task.error.isNullOrBlank()) Text("Failure: " + task.error)
                                            if (task.state == TaskState.COMPLETED) Text("Completed in Room; see chat for verified result.")
                                            if (task.state == TaskState.QUEUED) {
                                                TextButton(onClick = {
                                                    startTask(task, ui.currentChatId)
                                                }) { Text(stringResource(R.string.run)) }
                                            }
                                            HorizontalDivider()
                                        }
                                    }
                                }
                            }
                            composable("Chat") {
                                LazyColumn(state = scroll,
                                    modifier = Modifier.fillMaxSize()
                                        .background(Brush.linearGradient(listOf(
                                            Color(0xFF1565C0).copy(alpha = 0.18f),
                                            Color(0xFF673AB7).copy(alpha = 0.18f),
                                            IgnacioLightBlue.copy(alpha = 0.24f))))
                                        .padding(horizontal = 16.dp),
                                    contentPadding = PaddingValues(vertical = 14.dp)) {
                                    if (ui.lines.isEmpty()) item {
                                        Text(stringResource(R.string.welcome),
                                            style = MaterialTheme.typography.headlineMedium,
                                            modifier = Modifier.padding(top = 48.dp))
                                    }
                                    if (ui.isLoading) item {
                                        Row(verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            CircularProgressIndicator(modifier = Modifier.size(18.dp),
                                                strokeWidth = 2.dp)
                                            Text(stringResource(R.string.thinking), style = MaterialTheme.typography.bodyMedium)
                                        }
                                    }
                                    items(ui.lines) { line ->
                                        Text(if (line.role == "user") stringResource(R.string.you) else stringResource(R.string.agent),
                                            color = MaterialTheme.colorScheme.primary,
                                            style = MaterialTheme.typography.labelMedium)
                                        Surface(shape = RoundedCornerShape(24.dp),
                                            color = if (line.role == "user")
                                                IgnacioUserBubble else IgnacioAgentBubble) {
                                            val cleanContent = if (line.role == "assistant") line.content.replace(Regex("^Task [a-fA-F0-9]+:\\s*"), "") else line.content
                                            Text(cleanContent, color = Color.White,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                                style = MaterialTheme.typography.bodyMedium)
                                        }
                                        TextButton(onClick = {
                                            scope.launch(Dispatchers.Main) {
                                                clipboard.setText(AnnotatedString(line.content))
                                                snackbarHostState.showSnackbar("تم النسخ")
                                            }
                                        }) {
                                            Text("⧉", style = MaterialTheme.typography.labelMedium)
                                            Spacer(Modifier.width(4.dp))
                                            Text("نسخ", style = MaterialTheme.typography.labelSmall)
                                        }
                                        Spacer(Modifier.height(12.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
