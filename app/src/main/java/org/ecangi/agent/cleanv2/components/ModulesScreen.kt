package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.modules.ModuleRisk
import org.ecangi.agent.iaaa.predictive.PredictiveModule
import org.ecangi.agent.iaaa.predictive.predictiveScreen

internal fun needsModuleConfirmation(risk: ModuleRisk): Boolean = risk != ModuleRisk.LOW
internal fun missingPermissions(all: List<String>, granted: (String) -> Boolean): List<String> = all.filterNot(granted)
internal fun riskLabel(risk: ModuleRisk, arabic: Boolean = java.util.Locale.getDefault().language == "ar") =
    if (!arabic) risk.name else when (risk) {
        ModuleRisk.LOW -> "منخفض"
        ModuleRisk.MEDIUM -> "متوسط"
        ModuleRisk.HIGH -> "مرتفع"
    }

/** What each switch does, in his words; a module without a line here shows its own description. */
private val arabicModuleDescriptions = mapOf(
    "screen" to "يقرأ إيجل الشاشة وينقر ويكتب ويمرّر في التطبيقات الأخرى. فعّل إيجل في إعدادات تسهيل الاستخدام. زر الإيقاف ظاهر دائماً.",
    "phone" to "يجهّز منبّهاً أو مؤقّتاً أو حدثاً أو مسودة بريد أو رسالة أو اتصالاً أو مساراً. أنت تضغط للحفظ أو الإرسال أو الاتصال.",
    "personal" to "يقرأ المواعيد ويجد أرقام جهات الاتصال ويلخّص الإشعارات الحديثة، باستثناء رموز الدخول وتطبيقات المصارف. لا يغيّر شيئاً ولا يرسل شيئاً.",
    "media" to "يلخّص فيديو YouTube أو يجيب عن سؤال عنه من رابطه. يحتاج مفتاح Gemini.",
    "projects" to "يتذكّر هدف كل مشروع وآخر حالاته وقراراته والخطوات المعلّقة.",
    "schedule" to "يرسل تذكيرات في الوقت الذي تختاره وإشعارات للمهام اليومية مثل موجز الصباح وتنبيهات الوظائف.",
    "photos" to "يعثر على الصور وينظّمها ويعدّلها ويزيل النسخ المكرّرة. يطلب موافقتك قبل التغيير ولا يحذف الصور نهائياً.",
    "long_tasks" to "يخطّط للمهام الطويلة وينفّذها خطوة بخطوة في الخلفية، ثم يتحقّق من الخطوات ويعرض النتيجة.",
    "radar" to "يرصد الفرص من المصادر المأذون بها ويعرضها للمراجعة من دون إرسال أو تقديم تلقائي.",
    "orchestra" to "يختار أفضل أداة لكل خطوة من تطبيقاتك وخوادم الأدوات، ويقترح بديلاً عند الفشل. لا ينفّذ بنفسه.",
    "learning" to "يعدّ على هاتفك فقط ما نجح وما فشل وما رفضته، ويقترح عليك قواعد. " +
        "لا تُطبَّق قاعدة إلا بموافقتك، ولا تغيّر أي صلاحية.",
    "composio" to "يعثر على أدوات التطبيقات ويجهّز لك رابط الربط بها."
)

internal fun moduleDescription(id: String, original: String, arabic: Boolean): String =
    if (arabic) arabicModuleDescriptions[id] ?: original else original

internal fun modulePermission(permission: String, arabic: Boolean): String = if (!arabic) permission else when (permission) {
    "android.permission.READ_CALENDAR" -> "قراءة التقويم"
    "android.permission.READ_CONTACTS" -> "قراءة جهات الاتصال"
    "android.permission.READ_MEDIA_IMAGES", "android.permission.READ_EXTERNAL_STORAGE" -> "قراءة الصور"
    "android.permission.READ_MEDIA_VISUAL_USER_SELECTED" -> "قراءة الصور المختارة"
    else -> permission
}

private fun auditAction(action: String) = when (action) {
    "enable" -> "تفعيل"
    "disable" -> "تعطيل"
    "stop_all" -> "إيقاف جميع الوحدات"
    "start" -> "بدء"
    "register" -> "تسجيل الوحدة"
    "tool" -> "استخدام أداة"
    else -> action
}

@Composable
private fun rowTitle(row: ModuleRegistry.Row, arabic: Boolean): String = when {
    row.id == PredictiveModule.ID -> stringResource(R.string.predictive_title)
    arabic -> oneLanguage(row.name, true)
    else -> row.name
}

@Composable
private fun rowDescription(row: ModuleRegistry.Row, arabic: Boolean): String =
    if (row.id == PredictiveModule.ID) stringResource(R.string.predictive_description)
    else moduleDescription(row.id, row.description, arabic)

@Composable
fun ModulesScreen(onDismiss: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val registry = remember(context) { ModuleRegistry.forApp(context) }
    ModulesScreenContent(registry, onDismiss)
}

@Composable
internal fun ModulesScreenContent(registry: ModuleRegistry, onDismiss: () -> Unit) {
    val rows by registry.rows.collectAsState()
    val arabic = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language == "ar"
    var confirmId by remember { mutableStateOf<String?>(null) }
    var showAudit by remember { mutableStateOf(false) }
    var showRadar by remember { mutableStateOf(false) }
    var showPredictive by remember { mutableStateOf(false) }
    var showLearning by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    val pending = rows.firstOrNull { it.id == confirmId }
    val context = LocalContext.current
    var askingFor by remember { mutableStateOf<String?>(null) }
    // Photos accepts either full or selected Android media access; all other modules retain their all-grants rule.
    val permissions = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val id = askingFor
        askingFor = null
        if (id == org.ecangi.agent.iaaa.photos.PhotosModule.ID) {
            if (!registry.setEnabled(id, true, confirmed = true)) feedback = "لم تُمنح أذونات الصور المطلوبة"
        } else if (id != null && result.values.all { it } && !registry.setEnabled(id, true, confirmed = true))
            feedback = "تعذّر التفعيل"
        else if (id != null && !result.values.all { it }) feedback = "لم تُمنح الأذونات المطلوبة"
    }
    // Android 14+: reselect only through an explicit owner button, without changing module enablement.
    val reselectPhotos = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()) { _ ->
        feedback = if (org.ecangi.agent.iaaa.photos.PhotosModule.hasPhotoPermission(
                org.ecangi.agent.iaaa.photos.PhotosModule.permissionsFor(android.os.Build.VERSION.SDK_INT)) {
                context.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED
            }) "" else if (arabic) "لم تُمنح أذونات الصور" else "Accès aux photos non accordé"
    }
    fun opened(asked: Boolean, id: String) = asked && rows.any { it.id == id && it.enabled }
    val own: (@Composable () -> Unit)? = when {
        opened(showRadar, "radar") -> { { org.ecangi.agent.iaaa.radar.radarScreen { showRadar = false } } }
        opened(showPredictive, PredictiveModule.ID) -> { { predictiveScreen(registry) { showPredictive = false } } }
        opened(showLearning, "learning") -> { { learningScreen { showLearning = false } } }
        else -> null
    }
    if (own != null) {
        own()
        return
    }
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
                        val action = if (arabic) auditAction(entry.action) else entry.action
                        val result = if (!arabic) entry.result.name else when (entry.result) {
                            org.ecangi.agent.iaaa.modules.ModuleAuditLog.Outcome.SUCCESS -> "نجح"
                            org.ecangi.agent.iaaa.modules.ModuleAuditLog.Outcome.DENIED -> "مرفوض"
                            org.ecangi.agent.iaaa.modules.ModuleAuditLog.Outcome.FAILED -> "أخفق"
                        }
                        val module = if (!arabic) entry.module else rows.firstOrNull { it.id == entry.module }
                            ?.let { oneLanguage(it.name, true) } ?: if (entry.module == "all") "كل الوحدات" else entry.module
                        Text("${entry.time} · $module · $action · $result",
                            style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    if (rows.isEmpty()) Text("لا توجد وحدات متاحة بعد. جميع الوحدات معطّلة افتراضياً.")
                    rows.forEach { row ->
                        HorizontalDivider()
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text(rowTitle(row, arabic), style = MaterialTheme.typography.titleMedium)
                                Text(rowDescription(row, arabic))
                                Text((if (arabic) "مستوى الخطر: " else "Risk: ") + riskLabel(row.risk, arabic))
                                if (row.permissions.isNotEmpty())
                                    Text((if (arabic) "أذونات أندرويد: " else "Android permissions: ") +
                                        row.permissions.joinToString { modulePermission(it, arabic) },
                                        style = MaterialTheme.typography.bodySmall)
                                if (row.id == "radar" && row.enabled) TextButton(onClick = { showRadar = true }) {
                                    Text(if (arabic) "فتح الرادار" else "Ouvrir le radar")
                                }
                                if (row.id == PredictiveModule.ID && row.enabled) {
                                    TextButton(onClick = { showPredictive = true }) {
                                        Text(stringResource(R.string.predictive_open))
                                    }
                                }
                                if (row.id == "learning" && row.enabled) TextButton(onClick = { showLearning = true }) {
                                    Text(LearningText.of(LocalConfiguration.current).open)
                                }
                                if (row.id == org.ecangi.agent.iaaa.photos.PhotosModule.ID && row.enabled &&
                                    android.os.Build.VERSION.SDK_INT >= 34 &&
                                    context.checkSelfPermission(android.Manifest.permission.READ_MEDIA_IMAGES) !=
                                        android.content.pm.PackageManager.PERMISSION_GRANTED) {
                                    TextButton(onClick = { reselectPhotos.launch(row.permissions.toTypedArray()) }) {
                                        Text(if (arabic) "اختيار صور إضافية" else "Choisir d’autres photos")
                                    }
                                }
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
                    if (rows.any { it.id == "personal" }) TextButton(onClick = {
                        runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                    }) { Text(if (arabic) "السماح بقراءة الإشعارات" else "السماح بقراءة الإشعارات / Notification access") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("إغلاق") } },
        dismissButton = { if (showAudit) TextButton(onClick = { showAudit = false }) { Text("رجوع") } }
    )
    pending?.let { module ->
        val name = if (arabic) oneLanguage(module.name, true) else module.name
        val description = moduleDescription(module.id, module.description, arabic)
        val displayedPermissions = module.permissions.map { modulePermission(it, arabic) }
        AlertDialog(
            onDismissRequest = { confirmId = null },
            title = { Text("تأكيد تفعيل $name") },
            text = { Text("مستوى الخطر: ${riskLabel(module.risk, arabic)}\n" +
                "ستتمكن الوحدة من الوصول إلى: $description\n" +
                "أذونات أندرويد: ${displayedPermissions.ifEmpty { listOf("لا أذونات إضافية") }.joinToString()}") },
            confirmButton = { TextButton(onClick = {
                val granted: (String) -> Boolean = { context.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }
                val missing = if (module.id == org.ecangi.agent.iaaa.photos.PhotosModule.ID) {
                    if (org.ecangi.agent.iaaa.photos.PhotosModule.hasPhotoPermission(module.permissions, granted))
                        emptyList() else module.permissions
                } else missingPermissions(module.permissions, granted)
                if (missing.isNotEmpty()) { askingFor = module.id; permissions.launch(missing.toTypedArray()) }
                else if (!registry.setEnabled(module.id, true, confirmed = true))
                    feedback = "تعذّر التفعيل. تحقق من أذونات أندرويد."
                confirmId = null
            }) { Text("موافق") } },
            dismissButton = { TextButton(onClick = { confirmId = null }) { Text("إلغاء") } }
        )
    }
}
