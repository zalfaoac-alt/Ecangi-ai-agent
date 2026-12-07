package org.ecangi.agent.cleanv2.components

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
    "forget" -> "Approve deleting memory?"
    "remember" -> "Approve saving to memory?"
    "web_search" -> "الموافقة على إرسال عبارة البحث؟ / Approve sending this search query?"
    "read_web_page" -> "Approve opening this page?"
    org.ecangi.agent.iaaa.photos.PhotoVisionApproval.TOOL -> "الموافقة على إرسال الصور إلى Gemini؟ / Approve sharing photos with Gemini?"
    org.ecangi.agent.iaaa.photos.PhotoVisionApproval.ATTACHMENT_TOOL -> "الموافقة على إرسال المرفق إلى Gemini؟ / Approve sharing the attachment with Gemini?"
    org.ecangi.agent.cleanv2.ModelAttachmentConsent.TOOL -> "الموافقة على إرسال نص المرفق؟ / Approve sending the attachment text?"
    "create_document" -> "الموافقة على إنشاء المستند؟"
    else -> "Approve saving a file?"
}

internal fun approvalExplanation(tool: String): String = when (tool) {
    "forget" -> "These memory entries will be deleted:"
    "remember" -> "The agent wants to keep this in its long-term memory. It may come from a page or " +
        "document it read, so check that it is really yours:"
    "web_search" -> "اطّلع Eagle على بيانات خاصة في هذا الطلب. راجع العبارة التي ستُرسَل إلى خدمة البحث. / Eagle read private material in this request. Review the query that would leave your phone."
    "read_web_page" -> "This address was not written by you and did not come from a search result. " +
        "Opening it could send information to that site. Address:"
    "create_document" -> "رح ينحفظ هذا المحتوى كمستند على تلفونك:"
    org.ecangi.agent.iaaa.photos.PhotoVisionApproval.TOOL -> "ستُرسَل الصور المذكورة والسؤال إلى Google للتحليل. اختر الرفض إذا لم توافق. / The listed photos and question will be sent to Google for analysis."
    org.ecangi.agent.iaaa.photos.PhotoVisionApproval.ATTACHMENT_TOOL -> "سيُرسَل المرفق والسؤال الموضحان إلى Google. / The listed attachment and prompt will be sent to Google."
    org.ecangi.agent.cleanv2.ModelAttachmentConsent.TOOL -> "سيُرسَل النص المعروض إلى DeepSeek فقط. / The text shown will be sent only to DeepSeek."
    else -> "This text will be saved as a file:"
}

/** Approve, Deny, or Deny and stop the whole request (the owner can stop at any moment). */
@Composable
fun ToolApprovalDialog(
    request: PendingToolApproval, onDecision: (String, Boolean) -> Unit, onStop: () -> Unit,
    outputMuted: Boolean, onToggleOutputMute: () -> Unit
) = key(request.id) {
    AlertDialog(
        onDismissRequest = { onDecision(request.id, false) },
        modifier = Modifier.testTag("eagle-amber-approval").border(2.dp, EaglePalette.Amber, RoundedCornerShape(27.dp)),
        shape = RoundedCornerShape(27.dp),
        containerColor = EaglePalette.Panel,
        title = {
            SideEffect { if (request.tool == "save_to_file") android.util.Log.i("EagleApprovalD1", "save dialog title composition committed event=${request.id.hashCode()}") }
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(approvalTitle(request.tool), color = EaglePalette.Amber, modifier = Modifier.weight(1f))
                VoiceOutputMuteButton(outputMuted, Modifier.testTag("eagle-approval-output-mute"),
                    onToggle = onToggleOutputMute)
            }
        },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(approvalExplanation(request.tool))
                if (request.target.isNotBlank()) Text(request.target, style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(vertical = 6.dp))
                if (request.preview.isNotBlank()) Text(request.preview, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Button(onClick = { onDecision(request.id, true) },
                colors = ButtonDefaults.buttonColors(containerColor = EaglePalette.Green,
                    contentColor = EaglePalette.Abyss)) { Text("Approve") }
        },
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
            }
        },
        confirmButton = { TextButton(onClick = onSave) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** One optional provider key: shows saved/missing, never the key itself. */
@Composable
private fun OptionalKeyField(provider: String, title: String) {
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
            "$provider key saved securely"
        } catch (e: Exception) {
            "$provider key save failed: " + e.javaClass.simpleName
        }
    }) { Text("Save $provider key") }
    if (status.isNotBlank()) Text(status)
}
