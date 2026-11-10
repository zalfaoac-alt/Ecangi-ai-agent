package org.ecangi.agent

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(
    provider: String,
    onProviderSelected: (String) -> Unit,
    language: String,
    onLanguageSelected: (String) -> Unit,
    onSaveKey: (String) -> Boolean,
    onExport: () -> Unit,
    onImport: () -> Unit,
    status: String,
    keySaved: Boolean
) {
    val clipboard = LocalClipboardManager.current
    val androidClipboard = LocalContext.current.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
    val diagnosticScope = rememberCoroutineScope()
    var diagnosticRunning by remember { mutableStateOf(false) }
    var diagnosticResult by remember { mutableStateOf("") }
    val context = LocalContext.current
    val diagnosticsExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) runCatching {
            context.contentResolver.openOutputStream(uri)?.use { stream ->
                stream.write(ProviderDiagnostics.exportJson().toByteArray(Charsets.UTF_8))
            } ?: error("Cannot open export destination")
        }.onFailure {
            android.widget.Toast.makeText(context, "Diagnostics export failed", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    val controls = remember(context) { EngineControls(context) }
    var internetAllowed by remember { mutableStateOf(controls.internetAllowed) }
    var agentStopped by remember { mutableStateOf(controls.stopped) }
    val searchPrefs = remember(context) { ProviderSettings(context) }
    val providerViewModel: SettingsViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val providerUi by providerViewModel.state.collectAsState()
    var unrestrictedSearch by remember { mutableStateOf(searchPrefs.unrestrictedSearch()) }
    var selfCritique by remember { mutableStateOf(searchPrefs.selfCritique()) }
    var revealKey by rememberSaveable { mutableStateOf(false) }
    var groqDraft by rememberSaveable { mutableStateOf("") }
    val keyDraft = groqDraft
    fun updateDraft(value: String) { groqDraft = value }
    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(stringResource(R.string.settings), style = MaterialTheme.typography.headlineMedium)
        Text(stringResource(R.string.provider), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.provider_key), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(if (keySaved) R.string.saved_key else R.string.missing_key), style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(
            value = keyDraft, onValueChange = { updateDraft(it) },
            label = { Text(stringResource(R.string.groq_key)) },
            visualTransformation = if (revealKey) VisualTransformation.None else PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            readOnly = false,
            enabled = true,
            shape = RoundedCornerShape(16.dp)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                val pasted = androidClipboard.primaryClip?.takeIf { it.itemCount > 0 }
                    ?.getItemAt(0)?.coerceToText(context)?.toString()
                    ?: clipboard.getText()?.text
                if (!pasted.isNullOrBlank()) updateDraft(pasted.trim())
                else android.widget.Toast.makeText(context, context.getString(R.string.clipboard_empty), android.widget.Toast.LENGTH_SHORT).show()
            }) { Text(stringResource(R.string.paste_key)) }
            TextButton(onClick = { revealKey = !revealKey }) { Text(stringResource(if (revealKey) R.string.hide else R.string.show)) }
        }
        Button(enabled = keyDraft.isNotBlank(), onClick = {
            if (onSaveKey(keyDraft.trim())) {
                android.widget.Toast.makeText(context, context.getString(R.string.key_saved_toast), android.widget.Toast.LENGTH_SHORT).show()
                updateDraft("")
            }
        }) { Text(stringResource(R.string.save_key)) }
        Button(enabled = !diagnosticRunning, onClick = {
            diagnosticRunning = true
            diagnosticResult = context.getString(R.string.testing_connection)
            diagnosticScope.launch {
                diagnosticResult = try {
                    withContext(Dispatchers.IO) {
                        runGroqDiagnostic(context)
                    }
                } finally {
                    diagnosticRunning = false
                }
            }
        }) { Text(stringResource(if (diagnosticRunning) R.string.testing else R.string.test_connection)) }
        if (diagnosticResult.isNotBlank()) {
            Text(diagnosticResult, style = MaterialTheme.typography.bodySmall)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("السماح بالإنترنت")
            Switch(checked = internetAllowed, onCheckedChange = { internetAllowed = it; controls.internetAllowed = it })
        }
        Button(onClick = {
            controls.stopped = true
            agentStopped = true
            context.stopService(android.content.Intent(context, AgentForegroundService::class.java))
            SovereignApprovalGate.denyPending()
        }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
            Text(if (language.startsWith("ar")) "إيقاف طارئ" else "Emergency stop")
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("إيقاف الوكيل (Kill Switch)")
            Switch(checked = agentStopped, onCheckedChange = { agentStopped = it; controls.stopped = it })
        }
        HorizontalDivider()
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Unrestricted Search (SearXNG)")
            Switch(checked = unrestrictedSearch, onCheckedChange = {
                searchPrefs.setUnrestrictedSearch(it); unrestrictedSearch = it
            })
        }
        Text("Uses searx.be when enabled; falls back to Tavily or DuckDuckGo if unavailable.")
        var tavilyDraft by rememberSaveable { mutableStateOf("") }
        OutlinedTextField(value = tavilyDraft, onValueChange = { tavilyDraft = it },
            label = { Text("Tavily API key (optional)") },
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedButton(enabled = tavilyDraft.isNotBlank(), onClick = {
            val saved = runCatching {
                GroqKeyStore(context, "tavily").save(tavilyDraft.trim())
                check(GroqKeyStore(context, "tavily").read() == tavilyDraft.trim())
            }.isSuccess
            if (saved) tavilyDraft = ""
            android.widget.Toast.makeText(context, if (saved) "Tavily key saved securely" else "Tavily key save failed", android.widget.Toast.LENGTH_SHORT).show()
        }) { Text("Save Tavily key") }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Self-Critique")
            Switch(checked = selfCritique, onCheckedChange = {
                searchPrefs.setSelfCritique(it); selfCritique = it
            })
        }
        Text("AI Providers", style = MaterialTheme.typography.titleMedium)
        var cloudflareAccountDraft by rememberSaveable { mutableStateOf("") }
        OutlinedTextField(value = cloudflareAccountDraft,
            onValueChange = { cloudflareAccountDraft = it },
            label = { Text("Cloudflare Account ID") },
            modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedButton(enabled = cloudflareAccountDraft.matches(Regex("[a-fA-F0-9]{32}")),
            onClick = {
                val saved = runCatching { CloudflareAccountSettings(context).saveAccountId(cloudflareAccountDraft) }.isSuccess
                if (saved) cloudflareAccountDraft = ""
                android.widget.Toast.makeText(context, if (saved) "Account ID saved" else "Save failed", android.widget.Toast.LENGTH_SHORT).show()
            }) { Text("Save Cloudflare Account ID") }
        var testAllRunning by remember { mutableStateOf(false) }
        var testAllResults by remember { mutableStateOf("") }
        Button(enabled = !testAllRunning, onClick = {
            testAllRunning = true
            diagnosticScope.launch {
                try {
                    testAllResults = withContext(Dispatchers.IO) {
                        ProviderDiagnostics.names.joinToString("\n") { name ->
                            "$name: " + ProviderDiagnostics.testConnection(context, name)
                        }
                    }
                } finally { testAllRunning = false }
            }
        }) { Text(if (testAllRunning) "Testing..." else "Test All Providers") }
        if (testAllResults.isNotBlank()) Text(testAllResults)
        OutlinedButton(onClick = {
            diagnosticsExportLauncher.launch("ignacio-diagnostics.json")
        }) { Text("Export Diagnostics") }

        Text("The router automatically selects among providers with saved credentials.")
        Text("Five API adapters configured. Availability requires valid keys, account settings and supported models.",
            style = MaterialTheme.typography.bodySmall)
        listOf("groq", "gemini", "openrouter", "cloudflare", "deepseek").forEach { name ->
            var draft by rememberSaveable(name) { mutableStateOf("") }
            var saved by remember(name) {
                mutableStateOf(runCatching { GroqKeyStore(context, name).read().isNotBlank() }.getOrDefault(false))
            }
            Text(name.replaceFirstChar { it.uppercase() } + if (saved) " (saved)" else " (no key)")
            OutlinedTextField(value = draft, onValueChange = { draft = it },
                label = { Text("$name API key") },
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedButton(enabled = draft.isNotBlank(), onClick = {
                val result = runCatching {
                    require(ApiKeyFormat.isValid(name, draft.trim())) { "Invalid key format" }
                    GroqKeyStore(context, name).save(draft.trim())
                    check(GroqKeyStore(context, name).read() == draft.trim())
                }
                if (result.isSuccess) {
                    saved = true
                    draft = ""
                    android.widget.Toast.makeText(context, "$name key saved", android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    android.widget.Toast.makeText(context, "Invalid key format or secure storage failed", android.widget.Toast.LENGTH_SHORT).show()
                }
            }) { Text("Save $name key") }
        }
        Text(stringResource(R.string.voice_hint))
        Text(stringResource(R.string.language), style = MaterialTheme.typography.titleMedium)
        listOf("en-US" to R.string.english, "fr-FR" to R.string.french,
            "ar-LB" to R.string.arabic_lebanon, "ar-SA" to R.string.arabic_standard).forEach { (code, label) ->
            Row {
                RadioButton(selected = language == code, onClick = { onLanguageSelected(code) })
                TextButton(onClick = { onLanguageSelected(code) }) { Text(stringResource(label)) }
            }
        }
        HorizontalDivider()
        Text(stringResource(R.string.data_management), style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onExport) { Text(stringResource(R.string.export_data)) }
            OutlinedButton(onClick = onImport) { Text(stringResource(R.string.import_data)) }
        }
        Text(stringResource(R.string.export_warning),
            style = MaterialTheme.typography.bodySmall)
        if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.primary)
    }
}
