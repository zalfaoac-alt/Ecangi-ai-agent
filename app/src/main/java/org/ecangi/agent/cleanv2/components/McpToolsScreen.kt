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
import kotlinx.coroutines.launch
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.mcp.*
import java.io.File
import org.ecangi.agent.cleanv2.offMain
import org.ecangi.agent.cleanv2.rememberMainScope

/** The owner's list of remote tool servers. Only here can automatic reading be allowed; the model cannot do it. */
@Composable
internal fun McpToolsScreen(onDismiss: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val lang = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language.let { if (it == "ar" ||
        it == "fr") it else "en" }
    val store = remember(context) { McpStore.at(File(context.noBackupFilesDir, "mcp_servers.json")) }
    val hub = remember(store) { McpHub(store, { McpClient(it.id, it.url) }) }
    val scope = rememberMainScope()
    var servers by remember { mutableStateOf(emptyList<McpServer>()) }
    var known by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    fun reload() { scope.launch {
        offMain { runCatching { store.all() } }.onSuccess { servers = it }
            .onFailure { message = tr("تعذّرت قراءة قائمة الخوادم. أعد فتح الصفحة."); failed = true }
        known = true
    } }
    fun run(work: () -> McpHub.Outcome) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val outcome = offMain {
                    runCatching(work).getOrElse { McpHub.Outcome(false, "STORE_UNAVAILABLE") }
                }
                message = if (outcome.ok) tr("تم الحفظ") else McpLabels.error(outcome.code, lang).orEmpty()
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
        title = { Text(tr("أدوات من خوادم أخرى")) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()).testTag("mcp-screen")) {
                Text(tr("لا يعمل شيء تلقائيًا حتى تسمح أنت. الأخضر فقط يُقرأ دون سؤال."))
                if (known && servers.isEmpty()) Text(tr("لا خوادم بعد. أضف أول خادم من هنا."))
                servers.forEach { s ->
                    val colors = s.tools.groupingBy { hub.assess(s, it).color }.eachCount()
                    Spacer(Modifier.height(10.dp))
                    Text(s.name, style = MaterialTheme.typography.titleSmall)
                    Text(McpLabels.summary(colors[McpColor.GREEN] ?: 0, colors[McpColor.YELLOW] ?: 0,
                        colors[McpColor.RED] ?: 0, lang))
                    McpLabels.error(s.lastError, lang)?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.announced()) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("القراءة التلقائية"), Modifier.weight(1f))
                        Switch(checked = s.ownerAutoRead, onCheckedChange = { on ->
                            run { store.update(s.id) { it.copy(ownerAutoRead = on) }; McpHub.Outcome(true, "OK") }
                        }, modifier = Modifier.named(tr("القراءة التلقائية")))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("الكلفة"), Modifier.weight(1f))
                        listOf(McpCost.FREE to tr("مجاني"), McpCost.PAID to tr("مدفوع"),
                            McpCost.UNKNOWN to tr("غير معروف")).forEach { (cost, label) ->
                            TextButton(onClick = { run { hub.setCost(s.id, cost) } }) { Text((if (s.cost == cost) "● " else "") + label) }
                        }
                    }
                    McpTestForm(s) { tool, args, expect, match ->
                        run { hub.addFixture(s.id, tool, args, expect, match) }
                    }
                    runCatching { hub.unresolved(s.id) }.getOrDefault(emptyList()).forEach { u ->
                        Text(tr("استدعاء مجهول النتيجة: ") + u.tool)
                        TextButton(enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)), onClick = { run { hub.clearUnknown(s.id, u.key) } }) {
                            Text(tr("تحققت بنفسي: اسمح بتكرار هذا الاستدعاء فقط"))
                        }
                    }
                    Row {
                        TextButton(enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)), onClick = { run { hub.refresh(s.id).let { r -> if (r.ok) hub.runFixtures(s.id) else r } } }) {
                            Text(tr("فحص")) }
                        TextButton(enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)), onClick = { run { store.remove(s.id); McpHub.Outcome(true, "OK") } }) {
                            Text(tr("إزالة")) }
                    }
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(name, { name = it }, label = { Text(tr("الاسم")) }, singleLine = true)
                OutlinedTextField(url, { url = it }, label = { Text("https://…") }, singleLine = true)
                if (message.isNotBlank()) Text(message, color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, modifier = Modifier.announced())
                TextButton(enabled = !busy && url.isNotBlank(), modifier = Modifier.why(WhyNot.first(busy to WhyNot.WORKING, url.isBlank() to tr("اكتب العنوان أولاً."))), onClick = {
                    val n = name; val u = url.trim()
                    run {
                        val added = hub.add(n, u, McpSource.OWNER, McpCost.UNKNOWN)
                        if (added.ok) { name = ""; url = ""; hub.refresh(added.text) } else added
                    }
                }) { Text(tr("إضافة خادم")) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("إغلاق")) } }
    )
}

/** The owner's known-answer test: a tool, an input, and a text the real answer must contain. Only this makes a tool green. */
@Composable
private fun McpTestForm(server: McpServer, onAdd: (String, String, String, McpMatch) -> Unit) {
    var tool by remember(server.id) { mutableStateOf("") }
    var args by remember(server.id) { mutableStateOf("{}") }
    var expect by remember(server.id) { mutableStateOf("") }
    var exact by remember(server.id) { mutableStateOf(true) }
    Text(tr("اختبار بجواب معروف"), style = MaterialTheme.typography.labelMedium)
    OutlinedTextField(tool, { tool = it }, label = { Text(tr("اسم الأداة")) }, singleLine = true)
    OutlinedTextField(args, { args = it }, label = { Text(tr("المدخلات JSON")) }, singleLine = true)
    OutlinedTextField(expect, { expect = it }, label = { Text(tr("نص يجب أن يظهر في الجواب")) }, singleLine = true)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(tr("الجواب يطابق النص تمامًا"), Modifier.weight(1f))
        Switch(checked = exact, onCheckedChange = { exact = it }, modifier = Modifier.named(tr("الجواب يطابق النص تمامًا")))
    }
    TextButton(enabled = tool.isNotBlank() && expect.isNotBlank(), modifier = Modifier.why(WhyNot.first((tool.isBlank() || expect.isBlank()) to tr("املأ الخانات أولاً."))), onClick = {
        onAdd(tool.trim(), args, expect, if (exact) McpMatch.EXACT else McpMatch.CONTAINS)
    }) {
        Text(tr("إضافة الاختبار")) }
}
