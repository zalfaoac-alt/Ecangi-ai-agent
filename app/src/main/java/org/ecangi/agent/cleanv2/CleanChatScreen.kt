package org.ecangi.agent.cleanv2

import android.content.Context
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import org.ecangi.agent.cleanv2.components.*
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.ArithmeticNativeTool
import org.ecangi.agent.iaaa.DeepSeekNativeProvider
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.ReadFileNativeTool
import org.ecangi.agent.iaaa.SaveToFileNativeTool
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.WebSearchNativeTool
import org.ecangi.agent.iaaa.MemoryProvider
import org.ecangi.agent.iaaa.tools.RememberNativeTool
import org.ecangi.agent.iaaa.tools.RecallNativeTool
import org.ecangi.agent.iaaa.tools.ForgetNativeTool
import org.ecangi.agent.iaaa.tools.ReadDocumentNativeTool
import org.ecangi.agent.iaaa.tools.ClockNativeTool
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class CleanChatActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { CleanChatScreen() } }
    }
}

private fun loadHistory(context: Context): List<ChatMessage> = try {
    val raw = context.getSharedPreferences("ignacio_minimal_chat", Context.MODE_PRIVATE)
        .getString("messages", "[]") ?: "[]"
    val array = JSONArray(raw)
    (0 until array.length()).map { index ->
        val row = array.getJSONObject(index)
        ChatMessage(row.getString("role"), row.getString("content"), row.optLong("timestamp", System.currentTimeMillis()))
    }.filter { it.role == "user" || it.role == "assistant" }.takeLast(40)
} catch (_: Exception) {
    emptyList()
}

private fun saveHistory(context: Context, messages: List<ChatMessage>) {
    val array = JSONArray()
    messages.takeLast(40).forEach { row ->
        array.put(JSONObject().put("role", row.role).put("content", row.content.take(4000)).put("timestamp", row.timestamp))
    }
    check(context.getSharedPreferences("ignacio_minimal_chat", Context.MODE_PRIVATE)
        .edit().putString("messages", array.toString()).commit()) { "History save failed" }
}

@Composable
fun CleanChatScreen() {
    val context = LocalContext.current.applicationContext
    val keyStore = remember(context) { GroqKeyStore(context, "deepseek") }
    val approvals = remember { SessionToolApproval() }
    val pending by approvals.pending.collectAsState()
    var messages by remember(context) { mutableStateOf(loadHistory(context)) }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var showSettings by remember { mutableStateOf(false) }
    var keyDraft by remember { mutableStateOf("") }
    var keyPresent by remember { mutableStateOf(false) }
    var settingsError by remember { mutableStateOf("") }
    var exportFile by remember { mutableStateOf<File?>(null) }
    val scope = rememberCoroutineScope()
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            try {
                val source = exportFile ?: throw IllegalStateException("No file selected")
                val root = File(context.filesDir, "agent_outputs").canonicalFile
                check(source.canonicalFile.parentFile == root && source.isFile)
                context.contentResolver.openOutputStream(uri)?.use { output ->
                    source.inputStream().use { inputStream -> inputStream.copyTo(output) }
                } ?: throw IllegalStateException("Cannot write export")
                error = "Exported " + source.name
            } catch (e: Exception) {
                error = "Export failed: " + e.javaClass.simpleName
            }
        }
        exportFile = null
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            val name = withContext(Dispatchers.IO) { FilePickerHelper.copyUriToDocuments(context, uri) }
            if (name != null) input = "اقرأ الملف: " + name else error = "File import failed"
        }
    }
    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull().orEmpty()
            if (spoken.isNotBlank()) input = spoken
        }
    }
    val scroll = rememberLazyListState()
    fun startVoiceInput() {
        try {
            voiceLauncher.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            })
        } catch (_: ActivityNotFoundException) {
            error = "Voice input is unavailable on this device."
        }
    }

    fun sendMessage() {
        val prompt = input.trim()
        if (prompt.isEmpty() || busy) return
        val previous = messages.takeLast(10)
        input = ""
        error = ""
        busy = true
        messages = (messages + ChatMessage("user", prompt)).takeLast(40)
        scope.launch {
            try {
                withContext(Dispatchers.IO) { saveHistory(context, messages) }
                val response = withContext(Dispatchers.IO) {
                    val memory = MemoryProvider.getOrInit {
                        File(context.filesDir, "sovereign_memory.json")
                    }
                    val arithmetic = ArithmeticNativeTool()
                    val web = WebSearchNativeTool()
                    val read = ReadFileNativeTool(context)
                    val save = SaveToFileNativeTool(context)
                    val remember = RememberNativeTool(memory)
                    val recall = RecallNativeTool(memory)
                    val forget = ForgetNativeTool(memory)
                    val clock = ClockNativeTool()
                    val readDoc = ReadDocumentNativeTool(
                        File(context.filesDir, "documents").also { it.mkdirs() }
                    )
                    NativeToolOrchestrator(
                        DeepSeekNativeProvider({ keyStore.read() }),
                        listOf(
                            arithmetic, web, read, save,
                            remember, recall, forget, readDoc, clock
                        ),
                        mapOf(
                            arithmetic.definition.name to ToolPermission.READ_ONLY,
                            web.definition.name to ToolPermission.READ_ONLY,
                            read.definition.name to ToolPermission.READ_ONLY,
                            save.definition.name to ToolPermission.APPROVAL_REQUIRED,
                            remember.definition.name to ToolPermission.READ_ONLY,
                            recall.definition.name to ToolPermission.READ_ONLY,
                            forget.definition.name to ToolPermission.APPROVAL_REQUIRED,
                            readDoc.definition.name to ToolPermission.READ_ONLY,
                            clock.definition.name to ToolPermission.READ_ONLY
                        ),
                        approvals
                    ).run(prompt, previous.map { it.role to it.content }).text
                }
                messages = (messages + ChatMessage("assistant", response)).takeLast(40)
                withContext(Dispatchers.IO) { saveHistory(context, messages) }
            } catch (e: Exception) {
                error = when {
                    e.message?.contains("API key missing") == true -> "Set your DeepSeek API key in Settings."
                    e.message?.contains("HTTP 401") == true -> "DeepSeek rejected the API key (401)."
                    else -> "Request failed: " + e.javaClass.simpleName
                }
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(messages.size, busy) {
        val total = messages.size + if (busy) 1 else 0
        if (total > 0) scroll.animateScrollToItem(total - 1)
    }

    pending?.let { request ->
        ToolApprovalDialog(request) { id, allowed -> approvals.decide(id, allowed) }
    }
    if (showSettings) {
        ChatSettingsDialog(
            keyPresent = keyPresent,
            keyDraft = keyDraft,
            settingsError = settingsError,
            onDraftChange = { keyDraft = it },
            onSave = {
                if (keyDraft.isBlank()) {
                    settingsError = "Enter a key."
                } else try {
                    val value = keyDraft.trim()
                    keyStore.save(value)
                    check(keyStore.read() == value)
                    keyDraft = ""
                    showSettings = false
                } catch (e: Exception) {
                    settingsError = "Secure key save failed: " + e.javaClass.simpleName
                }
            },
            onDismiss = { showSettings = false }
        )
    }

    Scaffold(
        topBar = {
            ChatTopBar(onSettings = {
                settingsError = ""
                keyDraft = ""
                keyPresent = try { keyStore.read().isNotBlank() }
                    catch (_: Exception) { settingsError = "Secure storage unavailable"; false }
                showSettings = true
            })
        },
        bottomBar = {
            Column {
                if (error.isNotBlank()) {
                    Text(error, color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 12.dp))
                }
                File(context.filesDir, "agent_outputs").listFiles()
                    ?.filter { it.isFile && it.extension == "txt" }
                    ?.sortedByDescending { it.lastModified() }
                    ?.take(2)
                    ?.forEach { file ->
                        TextButton(onClick = {
                            exportFile = file
                            exportLauncher.launch(file.name)
                        }) { Text("Export " + file.name) }
                    }
                ChatInputBar(
                    input = input,
                    onInputChange = { input = it },
                    busy = busy,
                    onSend = { sendMessage() },
                    onAttach = { importLauncher.launch("*/*") },
                    onVoice = { startVoiceInput() }
                )
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (messages.isEmpty()) {
                ChatEmptyState()
            } else {
                LazyColumn(
                    state = scroll,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    items(messages) { message -> ChatMessageItem(message) }
                    if (busy) item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Thinking...")
                        }
                    }
                }
            }
        }
    }
}
