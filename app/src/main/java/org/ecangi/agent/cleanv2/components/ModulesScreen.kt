package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.modules.ModuleRisk

internal fun needsModuleConfirmation(risk: ModuleRisk): Boolean = risk != ModuleRisk.LOW
internal fun missingPermissions(all: List<String>, granted: (String) -> Boolean): List<String> = all.filterNot(granted)
internal fun riskLabel(risk: ModuleRisk): String = when (risk) {
    ModuleRisk.LOW -> "LOW"
    ModuleRisk.MEDIUM -> "MEDIUM"
    ModuleRisk.HIGH -> "HIGH"
}

@Composable
fun ModulesScreen(onDismiss: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val registry = remember(context) { ModuleRegistry.forApp(context) }
    ModulesScreenContent(registry, onDismiss)
}

@Composable
internal fun ModulesScreenContent(registry: ModuleRegistry, onDismiss: () -> Unit) {
    val rows by registry.rows.collectAsState()
    var confirmId by remember { mutableStateOf<String?>(null) }
    var showAudit by remember { mutableStateOf(false) }
    var showEgress by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    val pending = rows.firstOrNull { it.id == confirmId }
    val context = LocalContext.current
    var askingFor by remember { mutableStateOf<String?>(null) }
    // Android asks the owner for each permission the module needs; the module turns on only if he allows them all.
    val permissions = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val id = askingFor
        askingFor = null
        if (id != null && result.values.all { it } && !registry.setEnabled(id, true, confirmed = true))
            feedback = "تعذّر التفعيل"
        else if (id != null && !result.values.all { it }) feedback = "لم تُمنح الأذونات المطلوبة"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (showAudit) "سجل إجراءات الوحدات" else if (showEgress) "الاتصالات الخارجية" else "الوحدات") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 480.dp)
                .verticalScroll(rememberScrollState())) {
                if (showAudit) {
                    val entries = registry.audit.read()
                    if (entries.isEmpty()) Text("لا توجد إجراءات مسجّلة")
                    entries.forEach { entry ->
                        Text("${entry.time} · ${entry.module} · ${entry.action} · ${entry.result}",
                            style = MaterialTheme.typography.bodySmall)
                    }
                } else if (showEgress) {
                    val sent = org.ecangi.agent.iaaa.network.OutboundGateway.entries().asReversed()
                    if (sent.isEmpty()) Text("لا توجد اتصالات خارجية مسجّلة")
                    val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
                    sent.forEach { e ->
                        Text("${fmt.format(java.util.Date(e.at))} · ${e.host} · ${e.purpose} · ${e.bytes} بايت",
                            style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    if (rows.isEmpty()) Text("لا توجد وحدات متاحة بعد. جميع الوحدات معطّلة افتراضياً.")
                    rows.forEach { row ->
                        HorizontalDivider()
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text(row.name, style = MaterialTheme.typography.titleMedium)
                                Text(row.description)
                                Text("Risk: ${riskLabel(row.risk)}")
                                if (row.permissions.isNotEmpty())
                                    Text("Android permissions: ${row.permissions.joinToString()}",
                                        style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(checked = row.enabled, onCheckedChange = { checked ->
                                if (checked && needsModuleConfirmation(row.risk)) confirmId = row.id
                                else if (!registry.setEnabled(row.id, checked))
                                    feedback = "تعذّر تغيير حالة الوحدة"
                            })
                        }
                    }
                    if (feedback.isNotBlank()) Text(feedback, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = {
                        if (!registry.stopAll()) feedback = "توقّفت الوحدات، لكن فشل تنظيف بعض الموارد"
                    }) { Text("إيقاف كل الوحدات") }
                    TextButton(onClick = { showAudit = true }) { Text("سجل الإجراءات") }
                    TextButton(onClick = { showEgress = true }) { Text("الاتصالات الخارجية") }
                    if (rows.any { it.id == "personal" }) TextButton(onClick = {
                        runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                    }) { Text("السماح بقراءة الإشعارات / Notification access") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("إغلاق") } },
        dismissButton = { if (showAudit || showEgress) TextButton(onClick = { showAudit = false; showEgress = false }) { Text("رجوع") } }
    )
    pending?.let { module ->
        AlertDialog(
            onDismissRequest = { confirmId = null },
            title = { Text("تأكيد تفعيل ${module.name}") },
            text = { Text("مستوى الخطر: ${riskLabel(module.risk)}\n" +
                "ستتمكن الوحدة من الوصول إلى: ${module.description}\n" +
                "أذونات أندرويد: ${module.permissions.ifEmpty { listOf("لا أذونات إضافية") }.joinToString()}") },
            confirmButton = { TextButton(onClick = {
                val missing = missingPermissions(module.permissions) { context.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }
                if (missing.isNotEmpty()) { askingFor = module.id; permissions.launch(missing.toTypedArray()) }
                else if (!registry.setEnabled(module.id, true, confirmed = true))
                    feedback = "تعذّر التفعيل. تحقق من أذونات أندرويد."
                confirmId = null
            }) { Text("موافق") } },
            dismissButton = { TextButton(onClick = { confirmId = null }) { Text("إلغاء") } }
        )
    }
}
