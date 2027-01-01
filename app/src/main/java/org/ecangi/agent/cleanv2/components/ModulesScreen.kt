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
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.modules.ModuleRisk
import org.ecangi.agent.iaaa.predictive.PredictiveModule
import org.ecangi.agent.iaaa.predictive.predictiveScreen

internal fun needsModuleConfirmation(risk: ModuleRisk): Boolean = risk != ModuleRisk.LOW
internal fun missingPermissions(all: List<String>, granted: (String) -> Boolean): List<String> = all.filterNot(granted)
internal fun riskLabel(risk: ModuleRisk): String = when (risk) {
    ModuleRisk.LOW -> tr("منخفض")
    ModuleRisk.MEDIUM -> tr("متوسط")
    ModuleRisk.HIGH -> tr("مرتفع")
}

/** What each switch does, in his words; a module without a line here shows its own description. */
internal fun moduleDescription(id: String, original: String): String = when (id) {
    "advanced-cognition" -> tr("يحلّل السؤال عبر مسارات مستقلة، ويختبر مقترحات التحسين محلياً، ولا يطبق أي تغيير تلقائياً.")
    "screen" -> tr("يقرأ إيجل الشاشة وينقر ويكتب ويمرّر في التطبيقات الأخرى. فعّل إيجل في إعدادات تسهيل الاستخدام. زر الإيقاف ظاهر دائماً.")
    "phone" -> tr("يجهّز منبّهاً أو مؤقّتاً أو حدثاً أو مسودة بريد أو رسالة أو اتصالاً أو مساراً. أنت تضغط للحفظ أو الإرسال أو الاتصال.")
    "personal" -> tr("يقرأ المواعيد ويجد أرقام جهات الاتصال ويلخّص الإشعارات الحديثة، باستثناء رموز الدخول وتطبيقات المصارف. لا يغيّر شيئاً ولا يرسل شيئاً.")
    "media" -> tr("يلخّص فيديو YouTube أو يجيب عن سؤال عنه من رابطه. يحتاج مفتاح Gemini.")
    "projects" -> tr("يتذكّر هدف كل مشروع وآخر حالاته وقراراته والخطوات المعلّقة.")
    "schedule" -> tr("يرسل تذكيرات في الوقت الذي تختاره وإشعارات للمهام اليومية مثل موجز الصباح وتنبيهات الوظائف.")
    "photos" -> tr("يعثر على الصور وينظّمها ويعدّلها ويزيل النسخ المكرّرة. يطلب موافقتك قبل التغيير ولا يحذف الصور نهائياً.")
    "long_tasks" -> tr("يخطّط للمهام الطويلة وينفّذها خطوة بخطوة في الخلفية، ثم يتحقّق من الخطوات ويعرض النتيجة.")
    "radar" -> tr("يرصد الفرص من المصادر المأذون بها ويعرضها للمراجعة من دون إرسال أو تقديم تلقائي.")
    "orchestra" -> tr("يختار أفضل أداة لكل خطوة من تطبيقاتك وخوادم الأدوات، ويقترح بديلاً عند الفشل. لا ينفّذ بنفسه.")
    "learning" -> tr("يعدّ على هاتفك فقط ما نجح وما فشل وما رفضته، ويقترح عليك قواعد. لا تُطبَّق قاعدة إلا بموافقتك، ولا تغيّر أي صلاحية.")
    "composio" -> tr("يعثر على أدوات التطبيقات ويجهّز لك رابط الربط بها.")
    "council" -> tr("يسأل أكثر من نموذج السؤال نفسه ويبيّن أين تختلف إجاباتها.")
    "overnight" -> tr("ينجز بحثاً تتركه لليل والهاتف يُشحن على Wi-Fi، ويُبقي ما له مصادر فقط، ويترك لك موجزاً صباحياً.")
    "mcp" -> tr("يعثر على أدوات تقدّمها خوادم أخرى ويستعملها، مع لون يبيّن مدى الثقة بكل منها.")
    "insight" -> tr("يجد خيارات غير ظاهرة لهدف مفتوح ويختبرها على مصادر حقيقية.")
    "commitments" -> tr("يجد الالتزامات في المصادر التي تسمح بها ويتابعها ويذكّرك ويجهّز مسودات المتابعة. لا يرسل شيئاً أبداً.")
    "documents" -> tr("ينشئ ملفات قابلة للفتح والمشاركة ويتحقّق منها.")
    else -> original
}

internal fun modulePermission(permission: String): String = when (permission) {
    "android.permission.READ_CALENDAR" -> tr("قراءة التقويم")
    "android.permission.READ_CONTACTS" -> tr("قراءة جهات الاتصال")
    "android.permission.READ_MEDIA_IMAGES", "android.permission.READ_EXTERNAL_STORAGE" -> tr("قراءة الصور")
    "android.permission.READ_MEDIA_VISUAL_USER_SELECTED" -> tr("قراءة الصور المختارة")
    else -> permission
}

private fun auditAction(action: String) = when (action) {
    "enable" -> tr("تفعيل")
    "disable" -> tr("تعطيل")
    "stop_all" -> tr("إيقاف جميع الوحدات")
    "start" -> tr("بدء")
    "register" -> tr("تسجيل الوحدة")
    "tool" -> tr("استخدام أداة")
    else -> action
}

/** Pure: the module's name in the chosen language; "عربي / English" names are in the dictionary under their Arabic half. */
internal fun moduleName(id: String, name: String): String = when (id) {
    "overnight" -> tr("عمل الليل")
    "council" -> tr("مجلس النماذج")
    "mcp" -> tr("أدوات من خوادم أخرى (MCP)")
    "insight" -> tr("محرّك الأفكار")
    else -> if (" / " in name) tr(oneLanguage(name, true)) else name
}

@Composable
private fun rowTitle(row: ModuleRegistry.Row): String =
    if (row.id == PredictiveModule.ID) stringResource(R.string.predictive_title) else moduleName(row.id, row.name)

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
    var showRadar by remember { mutableStateOf(false) }
    var showPredictive by remember { mutableStateOf(false) }
    var showLearning by remember { mutableStateOf(false) }
    var showPhoneFolder by remember { mutableStateOf(false) }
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
            if (!registry.setEnabled(id, true, confirmed = true)) feedback = tr("لم تُمنح أذونات الصور المطلوبة")
        } else if (id != null && result.values.all { it } && !registry.setEnabled(id, true, confirmed = true))
            feedback = tr("تعذّر التفعيل")
        else if (id != null && !result.values.all { it }) feedback = tr("لم تُمنح الأذونات المطلوبة")
    }
    // Android 14+: reselect only through an explicit owner button, without changing module enablement.
    val reselectPhotos = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()) { _ ->
        feedback = if (org.ecangi.agent.iaaa.photos.PhotosModule.hasPhotoPermission(
                org.ecangi.agent.iaaa.photos.PhotosModule.permissionsFor(android.os.Build.VERSION.SDK_INT)) {
                context.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED
            }) "" else tr("لم تُمنح أذونات الصور")
    }
    fun opened(asked: Boolean, id: String) = asked && rows.any { it.id == id && it.enabled }
    val own: (@Composable () -> Unit)? = when {
        opened(showRadar, "radar") -> { { org.ecangi.agent.iaaa.radar.radarScreen { showRadar = false } } }
        opened(showPredictive, PredictiveModule.ID) -> { { predictiveScreen(registry) { showPredictive = false } } }
        opened(showLearning, "learning") -> { { learningScreen { showLearning = false } } }
        opened(showPhoneFolder, "documents") -> { { phoneFolderSearchDialog { showPhoneFolder = false } } }
        else -> null
    }
    if (own != null) {
        own()
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (showAudit) tr("سجل الأفعال") else tr("الوحدات")) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 480.dp)
                .verticalScroll(rememberScrollState())) {
                if (showAudit) {
                    actionLogView()
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Text(tr("سجل إجراءات الوحدات"), style = MaterialTheme.typography.titleSmall)
                    val entries = registry.audit.read()
                    if (entries.isEmpty()) Text(tr("لا توجد إجراءات مسجّلة"))
                    entries.forEach { entry ->
                        val action = auditAction(entry.action)
                        val result = when (entry.result) {
                            org.ecangi.agent.iaaa.modules.ModuleAuditLog.Outcome.SUCCESS -> tr("نجح")
                            org.ecangi.agent.iaaa.modules.ModuleAuditLog.Outcome.DENIED -> tr("مرفوض")
                            org.ecangi.agent.iaaa.modules.ModuleAuditLog.Outcome.FAILED -> tr("أخفق")
                        }
                        val module = rows.firstOrNull { it.id == entry.module }
                            ?.let { moduleName(it.id, it.name) } ?: if (entry.module == "all") tr("كل الوحدات") else entry.module
                        Text("${org.ecangi.agent.iaaa.diag.Stamp.full(entry.time)} · $module · $action · $result",
                            style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    if (rows.isEmpty()) Text(tr("لا توجد وحدات متاحة بعد. جميع الوحدات معطّلة افتراضياً."))
                    rows.forEach { row ->
                        HorizontalDivider()
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text(rowTitle(row), style = MaterialTheme.typography.titleMedium)
                                Text(if (row.id == PredictiveModule.ID) stringResource(R.string.predictive_description)
                                    else moduleDescription(row.id, row.description))
                                Text(tr("مستوى الخطر: ") + riskLabel(row.risk))
                                if (row.permissions.isNotEmpty())
                                    Text(tr("أذونات أندرويد: ") +
                                        row.permissions.joinToString { modulePermission(it) },
                                        style = MaterialTheme.typography.bodySmall)
                                if (row.id == "radar" && row.enabled) TextButton(onClick = { showRadar = true }) {
                                    Text(tr("فتح الرادار"))
                                }
                                if (row.id == PredictiveModule.ID && row.enabled) {
                                    TextButton(onClick = { showPredictive = true }) {
                                        Text(stringResource(R.string.predictive_open))
                                    }
                                }
                                if (row.id == "learning" && row.enabled) TextButton(onClick = { showLearning = true }) {
                                    Text(LearningText.of(LocalConfiguration.current).open)
                                }
                                if (row.id == "documents" && row.enabled) {
                                    TextButton(onClick = { showPhoneFolder = true }) {
                                        Text(stringResource(R.string.phone_folder_title))
                                    }
                                }
                                if (row.id == org.ecangi.agent.iaaa.photos.PhotosModule.ID && row.enabled &&
                                    android.os.Build.VERSION.SDK_INT >= 34 &&
                                    context.checkSelfPermission(android.Manifest.permission.READ_MEDIA_IMAGES) !=
                                        android.content.pm.PackageManager.PERMISSION_GRANTED) {
                                    TextButton(onClick = { reselectPhotos.launch(row.permissions.toTypedArray()) }) {
                                        Text(tr("اختيار صور إضافية"))
                                    }
                                }
                            }
                            Switch(checked = row.enabled, onCheckedChange = { checked ->
                                if (checked && needsModuleConfirmation(row.risk)) confirmId = row.id
                                else if (!registry.setEnabled(row.id, checked))
                                    feedback = tr("تعذّر تغيير حالة الوحدة")
                            }, modifier = Modifier.named(moduleName(row.id, row.name)))
                        }
                    }
                    if (feedback.isNotBlank()) Text(feedback, color = MaterialTheme.colorScheme.error, modifier = Modifier.announced())
                    TextButton(onClick = {
                        if (!registry.stopAll()) feedback = tr("توقّفت الوحدات، لكن فشل تنظيف بعض الموارد")
                    }) { Text(tr("إيقاف كل الوحدات")) }
                    TextButton(onClick = { showAudit = true }) { Text(tr("سجل الإجراءات")) }
                    if (rows.any { it.id == "personal" }) TextButton(onClick = {
                        runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                    }) { Text(tr("السماح بقراءة الإشعارات")) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("إغلاق")) } },
        dismissButton = { if (showAudit) TextButton(onClick = { showAudit = false }) { Text(tr("رجوع")) } }
    )
    pending?.let { module ->
        val name = moduleName(module.id, module.name)
        val description = moduleDescription(module.id, module.description)
        val displayedPermissions = module.permissions.map { modulePermission(it) }
        AlertDialog(
            onDismissRequest = { confirmId = null },
            title = { Text(tr("تأكيد تفعيل %s", name)) },
            text = {
                ShieldThisQuestion()
                Text(tr("مستوى الخطر: %s\nستتمكن الوحدة من الوصول إلى: %s\nأذونات أندرويد: %s",
                riskLabel(module.risk), description,
                displayedPermissions.ifEmpty { listOf(tr("لا أذونات إضافية")) }.joinToString())) },
            confirmButton = { TextButton(onClick = {
                val granted: (String) -> Boolean = { context.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }
                val missing = if (module.id == org.ecangi.agent.iaaa.photos.PhotosModule.ID) {
                    if (org.ecangi.agent.iaaa.photos.PhotosModule.hasPhotoPermission(module.permissions, granted))
                        emptyList() else module.permissions
                } else missingPermissions(module.permissions, granted)
                if (missing.isNotEmpty()) { askingFor = module.id; permissions.launch(missing.toTypedArray()) }
                else if (!registry.setEnabled(module.id, true, confirmed = true))
                    feedback = tr("تعذّر التفعيل. تحقق من أذونات أندرويد.")
                confirmId = null
            }) { Text(tr("موافق")) } },
            dismissButton = { TextButton(onClick = { confirmId = null }) { Text(tr("إلغاء")) } }
        )
    }
}
