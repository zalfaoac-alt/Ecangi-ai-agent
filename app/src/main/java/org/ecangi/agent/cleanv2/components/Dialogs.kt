package org.ecangi.agent.cleanv2.components

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.testTag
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
    "composio_execute" -> "Approve external action?"
    "forget" -> "Approve deleting memory?"
    "remember" -> "Approve saving to memory?"
    "web_search" -> "الموافقة على إرسال عبارة البحث؟ / Approve sending this search query?"
    "read_web_page" -> "Approve opening this page?"
    org.ecangi.agent.iaaa.photos.PhotoVisionApproval.TOOL -> "الموافقة على إرسال الصور إلى Gemini؟ / Approve sharing photos with Gemini?"
    "create_document" -> "الموافقة على إنشاء المستند؟"
    else -> "Approve saving a file?"
}

internal fun approvalExplanation(tool: String): String = when (tool) {
    "composio_execute" -> "Review this action and the account that will be used."
    "forget" -> "These memory entries will be deleted:"
    "remember" -> "The agent wants to keep this in its long-term memory. It may come from a page or " +
        "document it read, so check that it is really yours:"
    "web_search" -> "اطّلع Eagle على بيانات خاصة في هذا الطلب. راجع العبارة التي ستُرسَل إلى خدمة البحث. / Eagle read private material in this request. Review the query that would leave your phone."
    "read_web_page" -> "This address was not written by you and did not come from a search result. " +
        "Opening it could send information to that site. Address:"
    "create_document" -> "رح ينحفظ هذا المحتوى كمستند على تلفونك:"
    org.ecangi.agent.iaaa.photos.PhotoVisionApproval.TOOL -> "ستُرسَل الصور المذكورة والسؤال إلى Google للتحليل. اختر الرفض إذا لم توافق. / The listed photos and question will be sent to Google for analysis."
    else -> "This text will be saved as a file:"
}

/** Pure: one language only (owner's test, Dec 11 2026): "عربي / English" shows the Arabic half on an Arabic screen. */
internal fun oneLanguage(text: String, arabic: Boolean): String {
    val parts = text.split(" / ", limit = 2)
    if (parts.size < 2) return text
    val (first, second) = parts[0] to parts[1]
    val firstIsArabic = first.any { it in '\u0600'..'\u06FF' }
    return if (arabic == firstIsArabic) first else second
}

/** Approve, Deny, or Deny and stop the whole request (the owner can stop at any moment). */
@Composable
fun ToolApprovalDialog(request: PendingToolApproval, onDecision: (String, Boolean) -> Unit, onStop: () -> Unit) {
    val arabic = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language == "ar"
    val connector = request.connector
    var account by remember(request.id) { mutableStateOf(connector?.accounts?.singleOrNull()?.first) }
    var typed by remember(request.id) { mutableStateOf("") }
    var allowAlways by remember(request.id) { mutableStateOf(false) }
    val context = LocalContext.current
    var voiceAccount by remember(request.id) { mutableStateOf<String?>(null) }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val selected = voiceAccount
        voiceAccount = null
        val phrase = result.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (connector?.strict == false && selected != null && selected == account &&
            result.resultCode == android.app.Activity.RESULT_OK &&
            org.ecangi.agent.iaaa.composio.ComposioGate.voiceYes(phrase)) connector.submit(selected, "", false)
    }
    AlertDialog(
        onDismissRequest = { onDecision(request.id, false) },
        modifier = Modifier.testTag("eagle-amber-approval").border(2.dp, EaglePalette.Amber, RoundedCornerShape(27.dp)),
        shape = RoundedCornerShape(27.dp),
        containerColor = EaglePalette.Panel,
        title = { Text(oneLanguage(approvalTitle(request.tool), arabic), color = EaglePalette.Amber) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(oneLanguage(approvalExplanation(request.tool), arabic))
                if (request.target.isNotBlank()) Text(request.target, style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(vertical = 6.dp))
                if (request.preview.isNotBlank()) Text(request.preview, style = MaterialTheme.typography.bodySmall)
                connector?.accounts?.forEach { (id, label) ->
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        RadioButton(selected = account == id, onClick = { account = id })
                        Text(if (label == id) id else "$label ($id)")
                    }
                }
                if (connector?.strict == true)
                    OutlinedTextField(typed, { typed = it }, label = { Text("Type CONFIRM") }, singleLine = true)
                if (connector?.allowRemember == true) Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(checked = allowAlways, onCheckedChange = { allowAlways = it })
                    Text("Always allow this tool for this account")
                }
                if (connector?.strict == false) TextButton(enabled = account != null && voiceAccount == null, onClick = {
                    voiceAccount = account
                    val intent = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                            android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "ar-LB")
                        .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "قل نعم للموافقة على هذا الإجراء")
                    runCatching { voice.launch(intent) }.onFailure { voiceAccount = null }
                }) { Text("Confirm by voice") }
            }
        },
        confirmButton = {
            Button(onClick = {
                if (connector == null) onDecision(request.id, true)
                else account?.let { connector.submit(it, typed, allowAlways) }
            }, enabled = connector == null || (account != null && (!connector.strict || typed == "CONFIRM")),
                colors = ButtonDefaults.buttonColors(containerColor = EaglePalette.Green,
                    contentColor = EaglePalette.Abyss)) { Text(if (arabic) "نفّذ" else "Approve") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { onDecision(request.id, false); onStop() }) { Text(if (arabic) "لا، وأوقف الطلب" else "Deny and stop") }
                TextButton(onClick = { onDecision(request.id, false) }) { Text(if (arabic) "لا" else "Deny") }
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
    var geminiPresent by remember { mutableStateOf(runCatching { geminiStore.read().isNotBlank() }.getOrDefault(false)) }
    var showModules by remember { mutableStateOf(false) }
    var showProposals by remember { mutableStateOf(false) }
    var showMemory by remember { mutableStateOf(false) }
    var showVoice by remember { mutableStateOf(false) }
    if (showMemory) { DeepMemoryScreen(onDismiss = { showMemory = false }); return }
    if (showModules) { ModulesScreen(onDismiss = { showModules = false }); return }
    if (showProposals) { ProposalsScreen(onDismiss = { showProposals = false }); return }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("API keys") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(KeyStatusText.line("DeepSeek", keyPresent))
                Text(if (keyPresent) "Enter a replacement to change it." else "Enter your DeepSeek API key.")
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
                Text(KeyStatusText.line("Gemini", geminiPresent))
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
                        geminiPresent = true
                    } catch (e: Exception) {
                        geminiStatus = "Gemini key save failed: " + e.javaClass.simpleName
                    }
                }) { Text("Save Gemini key") }
                if (geminiStatus.isNotBlank()) Text(geminiStatus)
                Text("Images are analyzed by Gemini; descriptions are sent to DeepSeek.")
                Row {
                    TextButton(onClick = { showModules = true }) { Text("الوحدات / Modules") }
                    TextButton(onClick = { showMemory = true }) { Text("الذاكرة / Memory") }
                }
                // Own row: a third button in the row above was pushed off narrow screens (owner could not find it).
                TextButton(onClick = { showVoice = true }) { Text("🎤 الصوت / Voice") }
                if (showVoice) VoiceSettingsDialog(onClose = { showVoice = false })
                var showHealth by remember { mutableStateOf(false) }
                TextButton(onClick = { showHealth = true }) { Text("🩺 صحة إيجل / Health") }
                if (showHealth) HealthDialog(onClose = { showHealth = false })
                UsageCard()
                var locked by remember { mutableStateOf(org.ecangi.agent.cleanv2.AppLock.enabled(context)) }
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("قفل Eagle ببصمة الهاتف / Lock", Modifier.weight(1f))
                    Switch(checked = locked, onCheckedChange = { org.ecangi.agent.cleanv2.AppLock.setEnabled(context, it); locked = it })
                }
                Spacer(Modifier.height(12.dp))
                OptionalKeyField("Tavily", "Tavily web search — optional, better sources (free plan: tavily.com)")
                Text("Search words are sent to Tavily when this key is saved.")
                TextButton(onClick = { showProposals = true }) { Text("اقتراحات التحسين / Improvements") }
                Spacer(Modifier.height(12.dp))
                OptionalKeyField("Exa", "Exa web search for deep research — optional (free monthly credit: exa.ai)")
                Text("Search words are sent to Exa when this key is saved.")
                Spacer(Modifier.height(12.dp))
                OptionalKeyField("Composio", "Composio key", onSaved = { org.ecangi.agent.iaaa.composio.ComposioModule.clearConnection() })
                ComposioConnectCard()
                val connectorScope = rememberCoroutineScope()
                var clearResult by remember { mutableStateOf("") }
                TextButton(onClick = {
                    connectorScope.launch {
                        clearResult = withContext(Dispatchers.IO) {
                            runCatching { org.ecangi.agent.iaaa.composio.ComposioExecutionTool.clearRemembered(context) }
                                .fold({ "Composio permissions cleared." }, { "Could not clear Composio permissions." })
                        }
                    }
                }) { Text("Clear Composio Always Allow") }
                if (clearResult.isNotBlank()) Text(clearResult)
            }
        },
        confirmButton = { TextButton(onClick = onSave) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** Runtime-only action; never carried by a saved chat message or provider result. */
@Composable
internal fun ComposioConnectCard(
    turn: org.ecangi.agent.iaaa.live.LiveExecutionJournal? = null,
    inChat: Boolean = false
) {
    val context = LocalContext.current
    val link by org.ecangi.agent.iaaa.composio.ComposioModule.connection.collectAsState()
    val pending = link?.takeIf { !inChat || it.belongsTo(turn) } ?: return
    OutlinedCard {
        TextButton(onClick = {
            val url = org.ecangi.agent.iaaa.composio.ComposioModule.takeConnection(pending)
            if (url != null) runCatching {
                context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }) { Text("Connect ${pending.toolkit}") }
    }
}

/** One optional provider key: shows saved/missing, never the key itself. */
@Composable
private fun OptionalKeyField(provider: String, title: String, onSaved: () -> Unit = {}) {
    val context = LocalContext.current.applicationContext
    val store = remember(context) { GroqKeyStore(context, provider.lowercase()) }
    var draft by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var present by remember { mutableStateOf(runCatching { store.read().isNotBlank() }.getOrDefault(false)) }
    Text(title)
    Text(KeyStatusText.line(provider, present))
    OutlinedTextField(value = draft, onValueChange = { draft = it; status = "" },
        label = { Text("$provider API key") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
    TextButton(onClick = {
        status = try {
            require(draft.isNotBlank()) { "Enter $provider API key" }
            val key = draft.trim()
            store.save(key)
            check(store.read() == key) { "Key verification failed" }
            draft = ""
            present = true
            onSaved()
            "$provider key saved securely"
        } catch (e: Exception) {
            "$provider key save failed: " + e.javaClass.simpleName
        }
    }) { Text("Save $provider key") }
    if (status.isNotBlank()) Text(status)
}
