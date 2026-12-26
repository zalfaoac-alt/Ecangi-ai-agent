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
import org.ecangi.agent.R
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

/** Approve, Deny, or Deny and stop the whole request (the owner can stop at any moment). */
@Composable
fun ToolApprovalDialog(
    request: PendingToolApproval,
    onDecision: (String, Boolean) -> Unit,
    secure: Boolean = false,
    onStop: () -> Unit
) {
    val arabic = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language == "ar"
    val connector = request.connector
    var account by remember(request.id) { mutableStateOf(connector?.accounts?.singleOrNull()?.first) }
    var typed by remember(request.id) { mutableStateOf("") }
    var allowAlways by remember(request.id) { mutableStateOf(false) }
    val context = LocalContext.current
    val specialLabels = if (request.tool == "overnight_add")
        R.string.overnight_approve_title to R.string.overnight_approve_body
        else whatsAppApprovalResources(request.tool, secure)
    val titleText = specialLabels?.first?.let(context::getString) ?: approvalTitleIn(request.tool, arabic)
    val bodyText = specialLabels?.second?.let(context::getString) ?: approvalBodyIn(request.tool, arabic)
    fun label(id: Int, ar: String, en: String) = if (specialLabels != null) context.getString(id) else if (arabic) ar else en
    AlertDialog(
        onDismissRequest = { onDecision(request.id, false) },
        properties = androidx.compose.ui.window.DialogProperties(securePolicy = if (secure)
            androidx.compose.ui.window.SecureFlagPolicy.SecureOn else androidx.compose.ui.window.SecureFlagPolicy.Inherit),
        modifier = Modifier.testTag("eagle-amber-approval").border(2.dp, EaglePalette.Amber, RoundedCornerShape(27.dp)),
        shape = RoundedCornerShape(27.dp),
        containerColor = EaglePalette.Panel,
        title = { Text(titleText, color = EaglePalette.Amber) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(bodyText)
                approvalPreviewText(request, arabic)
                connector?.accounts?.forEach { (id, label) ->
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        RadioButton(selected = account == id, onClick = { account = id })
                        Text(accountName(label, id, arabic))
                    }
                }
                if (connector?.strict == true)
                    OutlinedTextField(typed, { typed = it }, singleLine = true,
                        label = { Text(if (arabic) "اكتب CONFIRM للتأكيد" else "Type CONFIRM") })
                if (connector?.allowRemember == true) Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(checked = allowAlways, onCheckedChange = { allowAlways = it })
                    Text(if (arabic) "اسمح دائمًا بهذه الأداة لهذا الحساب" else "Always allow this tool here")
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                if (connector == null) onDecision(request.id, true)
                else account?.let { connector.submit(it, typed, allowAlways) }
            }, enabled = connector == null || (account != null && (!connector.strict || typed == "CONFIRM")),
                colors = ButtonDefaults.buttonColors(containerColor = EaglePalette.Green,
                    contentColor = EaglePalette.Abyss)) { Text(label(R.string.wa_approve, "نفّذ", "Approve")) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { onDecision(request.id, false); onStop() }) { Text(label(R.string.wa_deny_stop, "لا، وأوقف الطلب", "Deny and stop")) }
                TextButton(onClick = { onDecision(request.id, false) }) { Text(label(R.string.wa_deny, "لا", "Deny")) }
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
    val arabic = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language == "ar"
    fun copy(ar: String, en: String) = if (arabic) ar else en
    val geminiStore = remember(context) { GroqKeyStore(context, "gemini") }
    var geminiDraft by remember { mutableStateOf("") }
    var geminiStatus by remember { mutableStateOf("") }
    var geminiPresent by remember { mutableStateOf(runCatching { geminiStore.read().isNotBlank() }.getOrDefault(false)) }
    var showModules by remember { mutableStateOf(false) }
    var showProposals by remember { mutableStateOf(false) }
    var showMcp by remember { mutableStateOf(false) }
    var showMemory by remember { mutableStateOf(false) }
    if (showMemory) { DeepMemoryScreen(onDismiss = { showMemory = false }); return }
    if (showModules) { ModulesScreen(onDismiss = { showModules = false }); return }
    if (showProposals) { ProposalsScreen(onDismiss = { showProposals = false }); return }
    if (showMcp) { McpToolsScreen(onDismiss = { showMcp = false }); return }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(copy("مفاتيح الخدمات", "API keys")) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(KeyStatusText.line("DeepSeek", keyPresent, arabic))
                Text(if (keyPresent) copy("أدخل مفتاحاً بديلاً لتغييره.", "Enter a replacement to change it.")
                    else copy("أدخل مفتاح DeepSeek.", "Enter your DeepSeek API key."))
                OutlinedTextField(
                    value = keyDraft,
                    onValueChange = onDraftChange,
                    label = { Text(copy("مفتاح DeepSeek", "API key")) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true
                )
                if (settingsError.isNotBlank())
                    Text(KeyStatusText.settingsError(settingsError, arabic), color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(12.dp))
                Text(copy("Gemini Vision لتحليل الصور فقط", "Gemini Vision — required only for image analysis"))
                Text(KeyStatusText.line("Gemini", geminiPresent, arabic,
                    !geminiPresent && runCatching { geminiStore.unavailable }.getOrDefault(true)))
                OutlinedTextField(
                    value = geminiDraft,
                    onValueChange = { geminiDraft = it; geminiStatus = "" },
                    label = { Text(KeyStatusText.field("Gemini", arabic)) },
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
                        geminiStatus = KeyStatusText.saved("Gemini", arabic)
                        geminiPresent = true
                    } catch (e: Exception) {
                        geminiStatus = KeyStatusText.failed("Gemini", e.javaClass.simpleName, arabic, geminiDraft.isBlank())
                    }
                }) { Text(KeyStatusText.save("Gemini", arabic)) }
                if (geminiStatus.isNotBlank()) Text(geminiStatus)
                Text(copy("يحلّل Gemini الصور، ثم تُرسَل أوصافها إلى DeepSeek.", "Images are analyzed by Gemini; descriptions are sent to DeepSeek."))
                Row {
                    TextButton(onClick = { showModules = true }) { Text(copy("الوحدات", "الوحدات / Modules")) }
                    TextButton(onClick = { showMemory = true }) { Text(copy("الذاكرة", "الذاكرة / Memory")) }
                }
                TextButton(onClick = { showMcp = true }) { Text(copy("🧰 الأدوات الخارجية", "🧰 External tools")) }
                // Own row: a third button in the row above was pushed off narrow screens (owner could not find it).
                var showHealth by remember { mutableStateOf(false) }
                TextButton(onClick = { showHealth = true }) { Text(copy("🩺 صحة إيجل", "🩺 صحة إيجل / Health")) }
                if (showHealth) HealthDialog(onClose = { showHealth = false })
                independenceEntry(); UsageCard(); SpendCard()
                var locked by remember { mutableStateOf(org.ecangi.agent.cleanv2.AppLock.enabled(context)) }
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(copy("قفل إيجل ببصمة الهاتف", "قفل Eagle ببصمة الهاتف / Lock"), Modifier.weight(1f))
                    Switch(checked = locked, onCheckedChange = { org.ecangi.agent.cleanv2.AppLock.setEnabled(context, it); locked = it })
                }
                Spacer(Modifier.height(12.dp))
                OptionalKeyField("Tavily", copy("بحث الويب عبر Tavily (اختياري، وتوجد خطة مجانية).", "Tavily web search — optional, better sources (free plan: tavily.com)"))
                Text(copy("بعد حفظ هذا المفتاح، تُرسَل عبارات البحث إلى Tavily.", "Search words are sent to Tavily when this key is saved."))
                TextButton(onClick = { showProposals = true }) { Text(copy("اقتراحات التحسين", "اقتراحات التحسين / Improvements")) }
                Spacer(Modifier.height(12.dp))
                OptionalKeyField("Exa", copy("بحث معمّق عبر Exa (اختياري، ويوجد رصيد مجاني شهري).", "Exa web search for deep research — optional (free monthly credit: exa.ai)"))
                Text(copy("بعد حفظ هذا المفتاح، تُرسَل عبارات البحث إلى Exa.", "Search words are sent to Exa when this key is saved."))
                Spacer(Modifier.height(12.dp))
                OptionalKeyField("Composio", copy("مفتاح كومبوزيو", "Composio key"), onSaved = { org.ecangi.agent.iaaa.composio.ComposioModule.clearConnection() })
                ComposioConnectCard()
                val connectorScope = rememberCoroutineScope()
                var clearResult by remember { mutableStateOf("") }
                TextButton(onClick = {
                    connectorScope.launch {
                        clearResult = withContext(Dispatchers.IO) {
                            runCatching { org.ecangi.agent.iaaa.composio.ComposioExecutionTool.clearRemembered(context) }
                                .fold({ copy("مُسحت أذونات كومبوزيو.", "Composio permissions cleared.") },
                                    { copy("تعذّر مسح أذونات كومبوزيو.", "Could not clear Composio permissions.") })
                        }
                    }
                }) { Text(copy("مسح أذونات السماح الدائم لكومبوزيو", "Clear Composio Always Allow")) }
                if (clearResult.isNotBlank()) Text(clearResult)
            }
        },
        confirmButton = { TextButton(onClick = onSave) { Text(copy("حفظ", "Save")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(copy("إلغاء", "Cancel")) } }
    )
}

/** Runtime-only action; never carried by a saved chat message or provider result. */
@Composable
internal fun ComposioConnectCard(
    turn: org.ecangi.agent.iaaa.live.LiveExecutionJournal? = null,
    inChat: Boolean = false
) {
    val context = LocalContext.current
    val arabic = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language == "ar"
    val link by org.ecangi.agent.iaaa.composio.ComposioModule.connection.collectAsState()
    val pending = link?.takeIf { !inChat || it.belongsTo(turn) } ?: return
    OutlinedCard {
        TextButton(onClick = {
            val url = org.ecangi.agent.iaaa.composio.ComposioModule.takeConnection(pending)
            if (url != null) runCatching {
                context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }) { Text(if (arabic) "اربط ${pending.toolkit}" else "Connect ${pending.toolkit}") }
    }
}

/** One optional provider key: shows saved/missing, never the key itself. */
@Composable
private fun OptionalKeyField(provider: String, title: String, onSaved: () -> Unit = {}) {
    val context = LocalContext.current.applicationContext
    val arabic = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language == "ar"
    val store = remember(context) { GroqKeyStore(context, provider.lowercase()) }
    var draft by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var present by remember { mutableStateOf(runCatching { store.read().isNotBlank() }.getOrDefault(false)) }
    Text(title)
    Text(KeyStatusText.line(provider, present, arabic,
        !present && runCatching { store.unavailable }.getOrDefault(true)))
    OutlinedTextField(value = draft, onValueChange = { draft = it; status = "" },
        label = { Text(KeyStatusText.field(provider, arabic)) }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
    TextButton(onClick = {
        status = try {
            require(draft.isNotBlank()) { "Enter $provider API key" }
            val key = draft.trim()
            store.save(key)
            check(store.read() == key) { "Key verification failed" }
            draft = ""
            present = true
            onSaved()
            KeyStatusText.saved(provider, arabic)
        } catch (e: Exception) {
            KeyStatusText.failed(provider, e.javaClass.simpleName, arabic, draft.isBlank())
        }
    }) { Text(KeyStatusText.save(provider, arabic)) }
    if (status.isNotBlank()) Text(status)
}

/** What the action touches and exactly what it will do: a plain sentence where Eagle knows the tool. */
@Composable
private fun approvalPreviewText(request: PendingToolApproval, arabic: Boolean) {
    val plain = ApprovalPhrases.sentence(request.tool, request.preview, arabic)
        ?: ApprovalWords.lines(request.preview, arabic)?.takeIf { request.target == request.tool }
    val pad = Modifier.padding(vertical = 6.dp)
    if (plain != null) Text(plain, style = MaterialTheme.typography.titleSmall, modifier = pad)
    else {
        if (request.target.isNotBlank())
            Text(request.target, style = MaterialTheme.typography.titleSmall, modifier = pad)
        if (request.preview.isNotBlank()) Text(request.preview, style = MaterialTheme.typography.bodySmall)
    }
}

/** Pure: a name the owner understands for an account row; a missing or "null" label never shows. */
internal fun accountName(label: String?, id: String, arabic: Boolean): String {
    val usable = label?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) && it != id }
    return usable?.let { "$it ($id)" }
        ?: (if (arabic) "حسابك المرتبط" else "Your linked account") + " ($id)"
}
