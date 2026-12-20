package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.mcp.*
import java.io.File

/** The owner's list of remote tool servers. Only here can automatic reading be allowed; the model cannot do it. */
@Composable
internal fun McpToolsScreen(onDismiss: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val lang = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language.let { if (it == "ar" ||
        it == "fr") it else "en" }
    val arabic = lang == "ar"
    fun copy(ar: String, en: String) = if (arabic) ar else en
    val store = remember(context) { McpStore.at(File(context.noBackupFilesDir, "mcp_servers.json")) }
    val hub = remember(store) { McpHub(store, { McpClient(it.id, it.url) }) }
    val scope = rememberCoroutineScope()
    var servers by remember { mutableStateOf(emptyList<McpServer>()) }
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    fun reload() { scope.launch { servers = withContext(Dispatchers.IO) { store.all() } } }
    fun run(work: () -> McpHub.Outcome) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val outcome = withContext(Dispatchers.IO) {
                    runCatching(work).getOrElse { McpHub.Outcome(false, "STORE_UNAVAILABLE") }
                }
                message = if (outcome.ok) copy("تم الحفظ", "Saved") else McpLabels.error(outcome.code, lang).orEmpty()
                failed = !outcome.ok
            } finally {
                busy = false
                reload()
            }
        }
    }
    LaunchedEffect(Unit) { reload() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(copy("أدوات من خوادم أخرى", "Tools from other servers")) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()).testTag("mcp-screen")) {
                Text(copy("لا يعمل شيء تلقائيًا حتى تسمح أنت. الأخضر فقط يُقرأ دون سؤال.",
                    "Nothing runs on its own until you allow it. Only green tools read without asking."))
                servers.forEach { s ->
                    val colors = s.tools.groupingBy { hub.assess(s, it).color }.eachCount()
                    Spacer(Modifier.height(10.dp))
                    Text(s.name, style = MaterialTheme.typography.titleSmall)
                    Text(McpLabels.summary(colors[McpColor.GREEN] ?: 0, colors[McpColor.YELLOW] ?: 0,
                        colors[McpColor.RED] ?: 0, lang))
                    McpLabels.error(s.lastError, lang)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(copy("القراءة التلقائية", "Automatic reading"), Modifier.weight(1f))
                        Switch(checked = s.ownerAutoRead, onCheckedChange = { on ->
                            scope.launch { withContext(Dispatchers.IO) { store.update(s.id) { it.copy(ownerAutoRead = on) } }; reload() }
                        })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(copy("الكلفة", "Cost"), Modifier.weight(1f))
                        listOf(McpCost.FREE to copy("مجاني", "Free"), McpCost.PAID to copy("مدفوع", "Paid"),
                            McpCost.UNKNOWN to copy("غير معروف", "Unknown")).forEach { (cost, label) ->
                            TextButton(onClick = { run { hub.setCost(s.id, cost) } }) { Text((if (s.cost == cost) "● " else "") + label) }
                        }
                    }
                    McpTestForm(s, arabic) { tool, args, expect, match ->
                        run { hub.addFixture(s.id, tool, args, expect, match) }
                    }
                    hub.unresolved(s.id).forEach { u ->
                        Text(copy("استدعاء مجهول النتيجة: ", "Call with unknown result: ") + u.tool)
                        TextButton(enabled = !busy, onClick = { run { hub.clearUnknown(s.id, u.key) } }) {
                            Text(copy("تحققت بنفسي: اسمح بتكرار هذا الاستدعاء فقط",
                                "I checked: allow repeating only this call"))
                        }
                    }
                    Row {
                        TextButton(enabled = !busy, onClick = { run { hub.refresh(s.id).let { r -> if (r.ok) hub.runFixtures(s.id) else r } } }) {
                            Text(copy("فحص", "Check")) }
                        TextButton(enabled = !busy, onClick = { scope.launch { withContext(Dispatchers.IO) { store.remove(s.id) }; reload() } }) {
                            Text(copy("إزالة", "Remove")) }
                    }
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(name, { name = it }, label = { Text(copy("الاسم", "Name")) }, singleLine = true)
                OutlinedTextField(url, { url = it }, label = { Text("https://…") }, singleLine = true)
                if (message.isNotBlank()) Text(message, color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                TextButton(enabled = !busy && url.isNotBlank(), onClick = {
                    val n = name; val u = url.trim()
                    run {
                        val added = hub.add(n, u, McpSource.OWNER, McpCost.UNKNOWN)
                        if (added.ok) { name = ""; url = ""; hub.refresh(added.text) } else added
                    }
                }) { Text(copy("إضافة خادم", "Add server")) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(copy("إغلاق", "Close")) } }
    )
}

/** The owner's known-answer test: a tool, an input, and a text the real answer must contain. Only this makes a tool green. */
@Composable
private fun McpTestForm(server: McpServer, arabic: Boolean, onAdd: (String, String, String, McpMatch) -> Unit) {
    var tool by remember(server.id) { mutableStateOf("") }
    var args by remember(server.id) { mutableStateOf("{}") }
    var expect by remember(server.id) { mutableStateOf("") }
    var exact by remember(server.id) { mutableStateOf(true) }
    fun copy(ar: String, en: String) = if (arabic) ar else en
    Text(copy("اختبار بجواب معروف", "Known-answer test"), style = MaterialTheme.typography.labelMedium)
    OutlinedTextField(tool, { tool = it }, label = { Text(copy("اسم الأداة", "Tool name")) }, singleLine = true)
    OutlinedTextField(args, { args = it }, label = { Text(copy("المدخلات JSON", "Input (JSON)")) }, singleLine = true)
    OutlinedTextField(expect, { expect = it }, label = { Text(copy("نص يجب أن يظهر في الجواب", "Text the answer must contain")) }, singleLine = true)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(copy("الجواب يطابق النص تمامًا", "Answer must equal the text exactly"), Modifier.weight(1f))
        Switch(checked = exact, onCheckedChange = { exact = it })
    }
    TextButton(enabled = tool.isNotBlank() && expect.isNotBlank(), onClick = {
        onAdd(tool.trim(), args, expect, if (exact) McpMatch.EXACT else McpMatch.CONTAINS)
    }) {
        Text(copy("إضافة الاختبار", "Add test")) }
}
