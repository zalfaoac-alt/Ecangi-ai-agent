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

internal fun approvalTitle(tool: String): String = when (tool) {
    "composio_execute" -> "Approve external action?"
    "forget" -> "Approve deleting memory?"
    "remember" -> "Approve saving to memory?"
    "web_search", "tool_find" -> "الموافقة على إرسال عبارة البحث؟ / Approve sending this search query?"
    "read_web_page" -> "Approve opening this page?"
    org.ecangi.agent.iaaa.photos.PhotoVisionApproval.TOOL -> "الموافقة على إرسال الصور إلى Gemini؟ / Approve sharing photos with Gemini?"
    org.ecangi.agent.iaaa.tools.PdfVisionConsent.TOOL -> "هل توافق على إرسال الصفحات الممسوحة؟ / Send scanned pages for OCR?"
    "create_document" -> "الموافقة على إنشاء المستند؟"
    "council_ask" -> "الموافقة على سؤال أكثر من نموذج؟ / Approve asking several models?"
    "mcp_act" -> "الموافقة على استعمال أداة خارجية؟ / Approve this external tool call?"
    "mcp_add_server" -> "الموافقة على إضافة خادم أدوات؟ / Approve adding this tool server?"
    else -> "Approve saving a file?"
}

internal fun approvalExplanation(tool: String): String = when (tool) {
    "composio_execute" -> "Review this action and the account that will be used."
    "forget" -> "These memory entries will be deleted:"
    "remember" -> "The agent wants to keep this in its long-term memory. It may come from a page or " +
        "document it read, so check that it is really yours:"
    "web_search", "tool_find" -> "اطّلع Eagle على بيانات خاصة في هذا الطلب. راجع العبارة التي ستُرسَل إلى خدمة البحث. / Eagle read private material in this request. Review the query that would leave your phone."
    "read_web_page" -> "This address was not written by you and did not come from a search result. " +
        "Opening it could send information to that site. Address:"
    org.ecangi.agent.iaaa.tools.PdfVisionConsent.TOOL -> "ستُرسل الصفحات الممسوحة من هذا الملف للتحليل. اسم الملف وعدد صفحاته: / Scanned pages of this file will be sent for OCR. File name and total pages:"
    "create_document" -> "رح ينحفظ هذا المحتوى كمستند على تلفونك:"
    "council_ask" -> "سيُرسَل هذا النص بالضبط إلى أكثر من شركة، وقد يكلّف. " +
        "قد يحوي تفاصيل من محادثتك إن وضعها النموذج فيه، " +
        "فاقرأه قبل الموافقة؛ ولا يُرسَل غيره. / Exactly this text goes to more than one company, and it may cost. " +
        "It may contain details from your chat if the model put them there, so read it first; nothing else is sent. " +
        "/ Ce texte exact est envoyé à plusieurs sociétés, avec un coût possible. Lisez-le avant d'approuver:"
    "mcp_act" -> "سيُرسَل هذا الطلب إلى خادم خارجي، وقد يغيّر شيئًا هناك أو يكلّف. " +
        "راجع الخادم والأداة والمدخلات. / " +
        "This request goes to an outside server and may change something there or cost money. Check the server, tool and input:"
    "mcp_add_server" -> "ستُضاف هذه الوجهة إلى قائمة الخوادم، ولن يعمل منها شيء دون موافقتك. / " +
        "This address will be added to the server list; nothing from it runs without your approval:"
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
    val titleText = specialLabels?.first?.let(context::getString) ?: oneLanguage(approvalTitle(request.tool), arabic)
    val bodyText = specialLabels?.second?.let(context::getString) ?: oneLanguage(approvalExplanation(request.tool), arabic)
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
                Text(KeyStatusText.line("Gemini", geminiPresent, arabic))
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
                UsageCard(); SpendCard()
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
    Text(KeyStatusText.line(provider, present, arabic))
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
