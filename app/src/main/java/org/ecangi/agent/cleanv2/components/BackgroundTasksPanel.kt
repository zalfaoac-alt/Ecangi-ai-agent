package org.ecangi.agent.cleanv2.components

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.ecangi.agent.cleanv2.ResearchReports
import org.ecangi.agent.cleanv2.offMain
import org.ecangi.agent.cleanv2.rememberMainScope
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.BackgroundTaskController
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.BackgroundTaskStop
import org.ecangi.agent.iaaa.BackgroundTaskWorker
import org.ecangi.agent.iaaa.researchReviewRequired
import org.ecangi.agent.iaaa.notice.NoticeOpen
import org.ecangi.agent.iaaa.progress.WorkLog

/** Pure panel selectors are also unit tested; Compose renders only these task states. */
internal fun incompleteTasks(tasks: List<BackgroundTaskStore.Task>) = tasks.filter {
    it.state != BackgroundTaskStore.State.COMPLETED &&
        it.state != BackgroundTaskStore.State.CANCELLED
}
internal fun completedTasks(tasks: List<BackgroundTaskStore.Task>) = tasks.filter {
    it.state == BackgroundTaskStore.State.COMPLETED
}
internal fun cancelledTasks(tasks: List<BackgroundTaskStore.Task>) = tasks.filter {
    it.state == BackgroundTaskStore.State.CANCELLED
}
internal fun taskTitle(task: BackgroundTaskStore.Task): String =
    task.steps.firstOrNull()?.instruction.orEmpty()
internal fun checkpointShowsChatTimestamp() = false
internal fun approvedDeletionId(target: String?, confirmed: Boolean): String? =
    target?.takeIf { confirmed }
/** Input busy state belongs exclusively to normal conversation, never WorkManager. */
internal fun conversationBusy(normalBusy: Boolean,
    backgroundTasks: List<BackgroundTaskStore.Task>) = normalBusy
/** A normal chat Stop must not call BackgroundTaskController.stop(). */
internal fun stopNormalConversation(onNormalStop: () -> Unit) = onNormalStop()
internal fun stopFeedback(wasStopped: Boolean): String? =
    if (wasStopped) tr("تم إيقاف المهمة") else null
internal fun completedAtLabel(completedAt: Long?): String? = completedAt?.let { org.ecangi.agent.iaaa.diag.Stamp.full(it) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BackgroundTaskInputs(
    input: String,
    onInputChange: (String) -> Unit,
    busy: Boolean,
    onSend: () -> Unit,
    onNormalStop: () -> Unit,
    onAttach: () -> Unit,
    onError: (String) -> Unit,
    attachments: List<String> = emptyList(),
    onRemoveAttachment: (String) -> Unit = {},
    taskAccessory: @Composable () -> Unit = {},
    approvalDialogOpen: Boolean = false, showLongTaskEntry: Boolean = true,
    tasksRequest: Int = 0, longTasksRequest: Int = 0,   // side-menu entries open these; the chat screen shows no links
    onCamera: () -> Unit = {},
    /** Every reading of the tasks, for the reports that belong in a chat. */
    onTasks: (List<BackgroundTaskStore.Task>, Map<String, WorkLog.Said>) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val app = context.applicationContext
    val controller = remember(app) { BackgroundTaskController(app) }
    val scope = rememberMainScope()
    var tasks by remember { mutableStateOf<List<BackgroundTaskStore.Task>>(emptyList()) }
    var panelOpen by remember { mutableStateOf(false) }
    val notificationPrefs = remember(app) {
        app.getSharedPreferences("ignacio_background_notification", 0)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    fun refresh() {
        scope.launch { tasks = offMain { controller.all() } }
    }
    val deliver by rememberUpdatedState(onTasks)
    LaunchedEffect(controller) {
        tasks = offMain { controller.recoverAbandoned(); controller.all() }
        deliver(tasks, offMain { ResearchReports.news(app, tasks) })
        if (incompleteTasks(tasks).isNotEmpty()) panelOpen = true
        while (isActive) {
            delay(1500)
            tasks = offMain { controller.all() }
            deliver(tasks, offMain { ResearchReports.news(app, tasks) })
        }
    }
    var longTasksOpen by remember(approvalDialogOpen) { mutableStateOf(false) }
    LaunchedEffect(tasksRequest) { if (tasksRequest > 0) panelOpen = true }
    LaunchedEffect(Unit) {
        NoticeOpen.background.collect { if (it) { NoticeOpen.showBackground(false); panelOpen = true } }
    }
    LaunchedEffect(longTasksRequest) { if (longTasksRequest > 0 && !approvalDialogOpen) longTasksOpen = true }
    fun create() {
        if (busy || input.isBlank()) return
        val instructions = try { BackgroundTaskStore.plan(input) }
            catch (e: IllegalArgumentException) { onError(e.message ?: tr("خطة غير صالحة")); return }
        if (Build.VERSION.SDK_INT >= 33 && !notificationPrefs.getBoolean("asked", false)) {
            notificationPrefs.edit().putBoolean("asked", true).apply()
            if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        scope.launch {
            try {
                offMain { controller.create(instructions) }
                onInputChange("")
                panelOpen = true
                refresh()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (_: BackgroundTaskStop.Refused) {
                onError(tr("إيجل متوقف الآن، فلم تُنشأ المهمة، وما كتبته باقٍ. فعّل الخدمة ثم أعد المحاولة."))
            } catch (_: Exception) { onError(tr("تعذّر إنشاء المهمة. لم يُحفظ شيء، وما كتبته باقٍ. أعد المحاولة.")) }
        }
    }
    Column {
        // Only running work earns a link on the chat screen; everything else is in the side menu.
        if (showLongTaskEntry || incompleteTasks(tasks).isNotEmpty()) FlowRow {
            if (incompleteTasks(tasks).isNotEmpty()) TextButton(onClick = { panelOpen = true }) { Text(tr("المهام الخلفية (%s)", incompleteTasks(tasks).size)) }
            if (showLongTaskEntry) LongTaskStatusButton(enabled = !approvalDialogOpen, onClick = { longTasksOpen = true })
            taskAccessory()
        }
        ChatInputBar(input, onInputChange, conversationBusy(busy, tasks),
            onSend = onSend, onStop = { stopNormalConversation(onNormalStop) }, onAttach = onAttach,
            onBackgroundTask = { create() }, attachments = attachments, onRemoveAttachment = onRemoveAttachment,
            onCamera = onCamera)
    }
    if (longTasksOpen) LongTasksDialog(onClose = { longTasksOpen = false })
    if (panelOpen) BackgroundTasksPanel(tasks,
        onClose = { panelOpen = false },
        onResume = { id -> scope.launch {
            val paused = tasks.any { it.id == id && it.state == BackgroundTaskStore.State.PAUSED }
            if (!done { controller.resume(id) } && paused)
                onError(offMain { controller.all() }.find { it.id == id && researchReviewRequired(it) }
                    ?.let(::pauseWords) ?: tr("تعذّر استئناف المهمة. راجع إعدادات الخصوصية والخدمة، ثم أعد المحاولة."))
            refresh()
        } },
        onStop = { id ->
            val stopped = offMain { controller.stop(id) }
            refresh()
            stopped
        },
        onDelete = { id -> scope.launch {
            if (!done { controller.delete(id) }) onError(tr("تعذّر حذف المهمة. بقيت في القائمة؛ أعد المحاولة."))
            refresh()
        } },
        onRefresh = { refresh() })
}

/** False when the phone's storage refused, or the task may not do that now. */
internal fun attempted(action: () -> Boolean): Boolean =
    try { action() } catch (_: java.io.IOException) { false } catch (_: SecurityException) { false }

private suspend fun done(action: () -> Boolean): Boolean = offMain { attempted(action) }

/** Why a task stands still and what he can do, never the code it is kept under. */
internal fun pauseWords(task: BackgroundTaskStore.Task): String? = when {
    task.errorCode == null -> null
    task.errorCode == "RESEARCH_EARLIER_VERSION" -> tr("بدأ هذا البحث قبل تحديث Eagle. احذفه واطلب البحث من جديد.")
    researchReviewRequired(task) -> tr("سجل هذا البحث تالف ولا يمكن إكماله. احذفه واطلب البحث من جديد.")
    task.errorCode == "RESEARCH_AUTHORITY_CHANGED" ->
        tr("توقف البحث لأن الخدمة أُوقفت أو تغيّرت إعدادات الخصوصية أو المزوّد. «استئناف» يكمله من حيث وصل.")
    task.errorCode == "RESEARCH_OUTCOME_UNKNOWN" -> tr("انقطع الاتصال عدة مرات. «استئناف» يكمل البحث من حيث وصل.")
    task.errorCode == "RESEARCH_BUDGET_REACHED" -> tr("توقف البحث: ميزانية الخدمة المدفوعة غير محددة أو بلغت حدها، ولم تستطع خدمة مجانية إكماله. حدّد الميزانية أو ارفعها أو أضف خدمة مجانية، ثم «استئناف».")
    task.errorCode == "RESEARCH_CREDIT_ENDED" -> tr("نفد رصيدك عند خدمة الذكاء. اشحنه ثم «استئناف».")
    task.errorCode == "RESEARCH_KEY_REFUSED" -> tr("رفضت الخدمة مفتاحك. تحقق منه في الإعدادات ثم «استئناف».")
    task.errorCode.startsWith("RESEARCH_") -> tr("تعذّر إكمال البحث. «استئناف» يكمله من حيث وصل.")
    task.errorCode == BackgroundTaskWorker.OWNER_STOPPED -> tr("توقفت لأن Eagle موقوف. شغّل الخدمة ثم اضغط «استئناف».")
    task.errorCode.startsWith("step_failed_") -> tr("تعذّر إكمال هذه الخطوة. «استئناف» يعيدها.")
    else -> tr("لم أجد في الصفحات المقروءة جملة تثبت النتيجة. «استئناف» يعيد الخطوة.")
}

/** The state of a task in his words, never the name used in the code. */
internal fun stateWords(state: BackgroundTaskStore.State): String = when (state) {
    BackgroundTaskStore.State.QUEUED -> tr("بالدور")
    BackgroundTaskStore.State.RUNNING -> tr("قيد التنفيذ")
    BackgroundTaskStore.State.PAUSED -> tr("متوقفة")
    BackgroundTaskStore.State.COMPLETED -> tr("انتهت")
    BackgroundTaskStore.State.CANCELLED -> tr("أُلغيت")
}

@Composable
fun BackgroundTasksPanel(
    tasks: List<BackgroundTaskStore.Task>, onClose: () -> Unit,
    onResume: (String) -> Unit, onStop: suspend (String) -> Boolean,
    onDelete: (String) -> Unit, onRefresh: () -> Unit
) {
    val scope = rememberMainScope()
    var deleteTarget by remember { mutableStateOf<String?>(null) }
    var stopMessage by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(tr("المهام الخلفية")) },
        text = {
            Column {
                if (stopMessage != null) Text(stopMessage!!, color = MaterialTheme.colorScheme.primary)
                if (tasks.isEmpty()) Text(tr("لا توجد مهام محفوظة"))
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    if (incompleteTasks(tasks).isNotEmpty()) item {
                        Text(tr("المهام غير المكتملة"), style = MaterialTheme.typography.titleMedium)
                    }
                    items(incompleteTasks(tasks), key = { it.id }) { task ->
                        Column(Modifier.padding(bottom = 12.dp)) {
                            Text(taskTitle(task), style = MaterialTheme.typography.titleSmall)
                            Text(tr("%s · الخطوة %s من %s", stateWords(task.state), task.next + 1, task.steps.size))
                            pauseWords(task)?.let { Text(it) }
                            Row {
                                if (task.state != BackgroundTaskStore.State.RUNNING && !researchReviewRequired(task))
                                    TextButton(onClick = { onResume(task.id) }) { Text(tr("استئناف")) }
                                if (task.state == BackgroundTaskStore.State.RUNNING ||
                                    task.state == BackgroundTaskStore.State.QUEUED)
                                    TextButton(onClick = {
                                        scope.launch {
                                            stopMessage = stopFeedback(onStop(task.id))
                                            onRefresh()
                                        }
                                    }) { Text(tr("إيقاف")) }
                                TextButton(onClick = { deleteTarget = task.id }) { Text(tr("حذف")) }
                            }
                        }
                    }
                    if (cancelledTasks(tasks).isNotEmpty()) item {
                        Text(tr("المهام الموقوفة"), style = MaterialTheme.typography.titleMedium)
                    }
                    items(cancelledTasks(tasks), key = { it.id }) { task ->
                        Column(Modifier.padding(bottom = 12.dp)) {
                            Text(taskTitle(task), style = MaterialTheme.typography.titleSmall)
                            Text(tr("أُوقفت · الخطوات %s من %s", task.next, task.steps.size),
                                style = MaterialTheme.typography.titleSmall)
                            StepCheckpoints(task)
                            TextButton(onClick = { deleteTarget = task.id }) { Text(tr("حذف")) }
                        }
                    }
                    if (completedTasks(tasks).isNotEmpty()) item {
                        Text(tr("المهام المنتهية"), style = MaterialTheme.typography.titleMedium)
                    }
                    items(completedTasks(tasks), key = { it.id }) { task ->
                        Column(Modifier.padding(bottom = 12.dp)) {
                            Text(taskTitle(task), style = MaterialTheme.typography.titleSmall)
                            val report = task.report
                            if (report == null) {
                                Text(tr("منتهية · عدد الخطوات %s", task.steps.size),
                                    style = MaterialTheme.typography.titleSmall)
                                StepCheckpoints(task)
                            } else {
                                Text(if (report.assessedComplete) tr("تقرير البحث متاح")
                                    else tr("انتهى البحث بنتيجة جزئية"))
                                ChatMessageItem(ChatMessage("assistant", report.answer, verification = report.verification),
                                    showTimestamp = false)
                            }
                            TextButton(onClick = { deleteTarget = task.id }) { Text(tr("حذف")) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(tr("إغلاق")) } },
        dismissButton = { TextButton(onClick = onRefresh) { Text(tr("تحديث")) } })
    deleteTarget?.let { id ->
        AlertDialog(onDismissRequest = { deleteTarget = null },
            title = { Text(tr("تأكيد حذف المهمة")) },
            text = { Text(tr("حذف المهمة ونتائجها المحفوظة؟")) },
            confirmButton = { TextButton(onClick = {
                approvedDeletionId(deleteTarget, true)?.let(onDelete)
                deleteTarget = null
            }) { Text(tr("حذف")) } },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text(tr("إلغاء")) } })
    }
}

/** Display only completed checkpoint results, including those retained after Stop. */
@Composable
private fun StepCheckpoints(task: BackgroundTaskStore.Task) {
    task.steps.filter { it.state == BackgroundTaskStore.StepState.COMPLETED }.forEach { step ->
        Text(step.instruction, style = MaterialTheme.typography.titleSmall)
        step.asked?.let { Text(tr("كما طلبتها: %s", it), style = MaterialTheme.typography.bodySmall) }
        completedAtLabel(step.completedAt)?.let { Text(tr("اكتملت: %s", it)) }
        val lines = step.citations.map {
            AnswerSourceFlow.Line(it.text, AnswerSourceFlow.Status.SUPPORTED, it.sourceId, it.quote)
        }
        if (step.text.isNotBlank()) ChatMessageItem(ChatMessage("assistant", step.text, verification = step.verification),
            showTimestamp = checkpointShowsChatTimestamp())
        else if (lines.isNotEmpty()) ChatMessageItem(ChatMessage("assistant", step.answer.orEmpty()),
            sourceLines = lines, showTimestamp = checkpointShowsChatTimestamp())
        if (step.discarded > 0) Text(tr("جمل غير موثّقة حُذفت: %s", step.discarded))
        Spacer(Modifier.height(8.dp))
    }
}
