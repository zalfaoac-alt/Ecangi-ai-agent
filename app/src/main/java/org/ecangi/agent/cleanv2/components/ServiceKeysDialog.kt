package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.cleanv2.offMain
import org.ecangi.agent.cleanv2.rememberMainScope
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.composio.ComposioExecutionTool
import org.ecangi.agent.iaaa.composio.ComposioModule
import org.ecangi.agent.iaaa.diag.ServiceCredentialCheck
import org.ecangi.agent.iaaa.diag.Stamp

/** Every key in one list; each is saved on its own, read back before Eagle says it is saved, and never shown. */
@Composable
internal fun serviceKeysDialog(onClose: () -> Unit) {
    AlertDialog(onDismissRequest = onClose, modifier = Modifier.testTag("eagle-service-keys"),
        title = { Text(tr("مفاتيح الخدمات")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(20.dp)) {
                ServiceKey.entries.forEach { service ->
                    keyField(service) { if (service == ServiceKey.COMPOSIO) ComposioModule.clearConnection() }
                }
                ComposioConnectCard()
                forgetComposioPermissions()
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(tr("إغلاق")) } })
}

/** The services Eagle has a key for, each with what it is for and what leaves the phone once its key is saved. */
internal enum class ServiceKey(val provider: String) {
    DEEPSEEK("DeepSeek"), GEMINI("Gemini"), TAVILY("Tavily"), EXA("Exa"), COMPOSIO("Composio");

    val use: String get() = when (this) {
        DEEPSEEK -> tr("النموذج الذي يفكّر ويجيب. تُرسَل إليه رسائلك.")
        GEMINI -> tr("يحلّل Gemini الصور، ثم تُرسَل أوصافها إلى DeepSeek.")
        TAVILY -> tr("بحث الويب عبر Tavily (اختياري، وتوجد خطة مجانية).") + " " +
            tr("بعد حفظ هذا المفتاح، تُرسَل عبارات البحث إلى Tavily.")
        EXA -> tr("بحث معمّق عبر Exa (اختياري، ويوجد رصيد مجاني شهري).") + " " +
            tr("بعد حفظ هذا المفتاح، تُرسَل عبارات البحث إلى Exa.")
        COMPOSIO -> tr("يربط إيجل بتطبيقاتك مثل البريد والتقويم (اختياري).")
    }
}

@Composable
private fun keyField(service: ServiceKey, onSaved: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val arabic = LocalConfiguration.current.locales[0].language == "ar"
    val name = service.provider
    val provider = name.lowercase()
    val store = remember(context) { GroqKeyStore(context, provider) }
    val scope = rememberMainScope()
    var proof by remember { mutableStateOf(runCatching { store.validation() }.getOrNull()) }
    var checking by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    var present by remember { mutableStateOf(runCatching { store.read().isNotBlank() }.getOrDefault(false)) }
    val closed = !present && runCatching { store.unavailable }.getOrDefault(true)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(name, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
        Text(service.use, style = MaterialTheme.typography.bodySmall)
        Text(KeyStatusText.line(name, present, arabic, closed),
            color = if (closed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.announced())
        if (present && !closed) {
            val seen = proof
            val checked = seen?.atTime(System.currentTimeMillis()) ?: ServiceCredentialCheck.Status.UNVERIFIED
            Text(KeyStatusText.checked(checked, arabic), modifier = Modifier.announced(), style = MaterialTheme.typography.bodySmall)
            if (seen != null) {
                Text(tr("آخر تحقق: %s", Stamp.full(seen.at)) + " · " +
                    tr(when (seen.basis) {
                        ServiceCredentialCheck.Basis.METADATA -> "بيانات الخدمة فقط"
                        ServiceCredentialCheck.Basis.STRUCTURED_RESPONSE -> "رد بحث متحقق من بنيته"
                        ServiceCredentialCheck.Basis.REQUEST_HTTP -> "استجابة HTTP سابقة"
                    }),
                    style = MaterialTheme.typography.bodySmall)
            }
            if (ServiceCredentialCheck.supported(provider)) {
                TextButton(enabled = !checking, modifier = Modifier.testTag("key-check-$provider").why(WhyNot.working(checking)), onClick = {
                    checking = true
                    scope.launch {
                        try {
                            proof = offMain {
                                val saved = store.credentialSnapshot() ?: return@offMain null
                                val evidence = ServiceCredentialCheck.check(provider, saved.key)
                                if (store.recordValidation(saved, evidence)) evidence else store.validation()
                            }
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                          catch (_: Exception) { proof = null; failed = true; status = tr("تعذّر حفظ نتيجة التحقق.") }
                        finally { checking = false }
                    }
                }) { Text(tr(if (checking) "جارٍ التحقق من المفتاح" else "تحقق من المفتاح (بيانات الخدمة فقط)")) }
            } else Text(tr("لا يوجد فحص مستقل مؤكد بلا استخدام؛ تظهر نتيجة الطلب المأذون التالي."),
                style = MaterialTheme.typography.bodySmall)
        }
        OutlinedTextField(value = draft, onValueChange = { draft = it; status = "" },
            modifier = Modifier.fillMaxWidth().testTag("key-${name.lowercase()}"),
            label = { Text(KeyStatusText.field(name, arabic)) },
            visualTransformation = PasswordVisualTransformation(), singleLine = true)
        TextButton(enabled = !checking, modifier = Modifier.testTag("key-save-${name.lowercase()}").why(WhyNot.working(checking)), onClick = {
            val saved = runCatching { saveKey(draft, store::save, store::read) }
            failed = saved.isFailure
            status = saved.fold({ KeyStatusText.saved(name, arabic) },
                { KeyStatusText.failed(name, it.javaClass.simpleName, arabic, draft.isBlank()) })
            if (saved.isSuccess) { draft = ""; present = true; proof = null; onSaved() }
        }) { Text(KeyStatusText.save(name, arabic)) }
        if (status.isNotBlank()) Text(status, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
    }
}

/** Saves the trimmed key and reads it back; anything else than the same key is a failure. */
internal fun saveKey(typed: String, save: (String) -> Unit, read: () -> String) {
    val key = typed.trim()
    require(key.isNotEmpty()) { "Enter the key first" }
    save(key)
    check(read() == key) { "Key verification failed" }
}

@Composable
private fun forgetComposioPermissions() {
    val context = LocalContext.current.applicationContext
    val scope = rememberMainScope()
    var result by remember { mutableStateOf("") }
    TextButton(onClick = {
        scope.launch {
            result = offMain {
                runCatching { ComposioExecutionTool.clearRemembered(context) }
                    .fold({ tr("مُسحت أذونات كومبوزيو.") }, { tr("تعذّر مسح أذونات كومبوزيو.") })
            }
        }
    }) { Text(tr("مسح أذونات السماح الدائم لكومبوزيو")) }
    if (result.isNotBlank()) Text(result, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}
