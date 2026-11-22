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
    var feedback by remember { mutableStateOf("") }
    val pending = rows.firstOrNull { it.id == confirmId }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (showAudit) "سجل إجراءات الوحدات" else "الوحدات") },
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
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("إغلاق") } },
        dismissButton = { if (showAudit) TextButton(onClick = { showAudit = false }) { Text("رجوع") } }
    )
    pending?.let { module ->
        AlertDialog(
            onDismissRequest = { confirmId = null },
            title = { Text("تأكيد تفعيل ${module.name}") },
            text = { Text("مستوى الخطر: ${riskLabel(module.risk)}\n" +
                "ستتمكن الوحدة من الوصول إلى: ${module.description}\n" +
                "أذونات أندرويد: ${module.permissions.ifEmpty { listOf("لا أذونات إضافية") }.joinToString()}") },
            confirmButton = { TextButton(onClick = {
                if (!registry.setEnabled(module.id, true, confirmed = true))
                    feedback = "تعذّر التفعيل. تحقق من أذونات أندرويد."
                confirmId = null
            }) { Text("موافق") } },
            dismissButton = { TextButton(onClick = { confirmId = null }) { Text("إلغاء") } }
        )
    }
}
