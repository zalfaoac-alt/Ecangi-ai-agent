package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.execution.ExecutionPolicy
import org.ecangi.agent.iaaa.execution.ExecutionStore
import org.ecangi.agent.iaaa.execution.ExecutionTasks
import org.ecangi.agent.iaaa.execution.ExecutionTools
import org.ecangi.agent.iaaa.execution.StepVerifier
import org.ecangi.agent.iaaa.execution.TaskBlocker
import org.ecangi.agent.iaaa.execution.TaskMachine.Event
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.ecangi.agent.iaaa.execution.TaskOrder
import org.ecangi.agent.iaaa.execution.TaskRunner
import org.ecangi.agent.iaaa.screen.ScreenPolicy

/** What the owner may press for a task in each state (pure, tested). */
enum class LongTaskAction(val label: String) {
    APPROVE(tr("موافقة وتنفيذ")), DENY(tr("رفض")), PAUSE(tr("إيقاف مؤقت")), RESUME(tr("استئناف")), CANCEL(tr("إلغاء")), DELETE(tr("حذف")),
    HAPPENED(tr("حصلت فعلاً، أكمل")), NOT_HAPPENED(tr("لم تحصل، أعِدها")), CONFIRM(tr("النتيجة صحيحة، تابع"))
}

/** [unproven] = a finished task without independent proof that he has not confirmed (tasks after it wait — T7-002). */
fun longTaskActions(state: State, unproven: Boolean = false): List<LongTaskAction> = when {
    state == State.COMPLETED && unproven -> listOf(LongTaskAction.CONFIRM, LongTaskAction.DELETE)
    state == State.WAITING_FOR_APPROVAL -> listOf(LongTaskAction.APPROVE, LongTaskAction.DENY)
    state == State.OUTCOME_UNKNOWN -> listOf(LongTaskAction.HAPPENED, LongTaskAction.NOT_HAPPENED, LongTaskAction.CANCEL)
    state == State.PAUSED -> listOf(LongTaskAction.RESUME, LongTaskAction.CANCEL)
    state.terminal -> listOf(LongTaskAction.DELETE)
    else -> listOf(LongTaskAction.PAUSE, LongTaskAction.CANCEL)
}

fun longTaskStateLabel(state: State): String = when (state) {
    State.CREATED, State.PLANNED -> tr("خطة جاهزة"); State.WAITING_FOR_APPROVAL -> tr("تنتظر موافقتك"); State.QUEUED -> tr("بالدور")
    State.RUNNING -> tr("قيد التنفيذ"); State.WAITING_FOR_RESOURCE -> tr("تنتظر الإنترنت أو الخدمة"); State.RETRYING -> tr("ستُعاد المحاولة")
    State.PAUSED -> tr("متوقفة"); State.VERIFYING -> tr("قيد التحقق"); State.COMPLETED -> tr("اكتملت (انظر ✓ و? لكل خطوة)")
    State.FAILED -> tr("توقفت"); State.CANCELLED -> tr("أُلغيت")
    State.OUTCOME_UNKNOWN -> tr("انقطعت خطوة أثناء تنفيذها: تحقّق إن حصلت")
}

/** Pure: the task he tapped in a notice, or those of its goal, before the others. */
internal fun focused(tasks: List<ExecutionStore.Task>, focus: String): List<ExecutionStore.Task> =
    if (focus.isEmpty()) tasks else tasks.sortedByDescending { it.id == focus || it.goalId == focus }

fun priorityMark(p: Int) = when (p) { TaskOrder.HIGH -> tr(" ⬆ عاجلة"); TaskOrder.LOW -> tr(" ⬇ غير عاجلة"); else -> "" }

fun goalLabel(s: org.ecangi.agent.iaaa.execution.GoalStore.Status) = when (s) {
    org.ecangi.agent.iaaa.execution.GoalStore.Status.ACTIVE -> tr("جارٍ"); org.ecangi.agent.iaaa.execution.GoalStore.Status.DONE -> tr("تحقّق")
    org.ecangi.agent.iaaa.execution.GoalStore.Status.OVERDUE -> tr("فات موعده"); org.ecangi.agent.iaaa.execution.GoalStore.Status.STOPPED -> tr("توقّف")
    org.ecangi.agent.iaaa.execution.GoalStore.Status.REVIEW -> tr("انتهت الخطة — هل تحقّق الهدف؟")
}

/** The step he is asked about, with what approving it allows (from ExecutionPolicy, never from the model). */
fun approvalLine(task: ExecutionStore.Task): String {
    val s = task.current ?: return ""
    val what = when (ExecutionPolicy.levelOf(s.tool)) {
        ExecutionPolicy.Level.REVERSIBLE -> tr("موافقة واحدة لكل الخطوات القابلة للتراجع في هذه المهمة")
        ExecutionPolicy.Level.PER_OPERATION -> tr("موافقة لهذه العملية فقط")
        else -> tr("يحتاج وجودك على الهاتف")
    }
    // A grouped approval must show the actual arguments of every remaining reversible operation it covers.
    val covered = if (ExecutionPolicy.levelOf(s.tool) == ExecutionPolicy.Level.REVERSIBLE)
        task.steps.withIndex().filter { it.index >= task.next &&
            ExecutionPolicy.levelOf(it.value.tool) == ExecutionPolicy.Level.REVERSIBLE }
    else listOf(IndexedValue(task.next, s))
    return covered.joinToString("\n") { (index, step) ->
        tr("الخطوة %s: %s (%s) — %s\nالتفاصيل كاملة: %s", index + 1, step.title, step.tool, what, step.args)
    }
}

internal data class LongTaskStatus(
    val approvals: Int = 0, val active: Int = 0, val results: Int = 0, val uncertain: Int = 0
)

internal fun longTaskStatus(tasks: List<ExecutionStore.Task>): LongTaskStatus {
    var approvals = 0
    var active = 0
    var results = 0
    var uncertain = 0
    for (task in tasks.distinctBy { it.id }) when (task.state) {
        State.WAITING_FOR_APPROVAL -> approvals++
        State.OUTCOME_UNKNOWN -> uncertain++
        State.QUEUED, State.RUNNING, State.RETRYING, State.VERIFYING, State.WAITING_FOR_RESOURCE -> active++
        State.COMPLETED, State.FAILED, State.CANCELLED -> results++
        else -> Unit
    }
    return LongTaskStatus(approvals, active, results, uncertain)
}

/** Register/unregister from Compose's UI apply/dispose, not a cancellable collector's dispatcher. */
@Composable
private fun rememberTaskSurfaceStarted(lifecycle: Lifecycle?): Boolean {
    var started by remember(lifecycle) {
        mutableStateOf(lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) == true)
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { source, _ ->
            started = source.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    return started
}

@Composable
internal fun LongTaskStatusButton(enabled: Boolean, showRows: Boolean = false, onClick: () -> Unit) {
    val local = LocalContext.current
    val app = local.applicationContext
    val lifecycle = local.componentActivity()?.lifecycle
    val started = rememberTaskSurfaceStarted(lifecycle)
    var tasks by remember(app) { mutableStateOf<List<ExecutionStore.Task>?>(null) }
    var unavailable by remember(app) { mutableStateOf(false) }
    LaunchedEffect(app, started) {
        // Do not keep opening the task file while chat is off-screen.
        if (started) {
            ExecutionStore.revision.collectLatest {
                try {
                    tasks = withContext(Dispatchers.IO) { ExecutionTasks.store(app).all() }
                    unavailable = false
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    tasks = null
                    unavailable = true
                }
            }
        }
    }
    val summary = tasks?.let(::longTaskStatus)?.let {
        when {
            it.approvals > 0 -> tr("%s تنتظر الإذن", it.approvals)
            it.uncertain > 0 -> tr("%s تحتاج تحققًا", it.uncertain)
            it.active > 0 -> tr("%s جارية أو بالدور", it.active)
            it.results > 0 -> tr("%s منتهية", it.results)
            else -> null
        }
    }
    val label = if (unavailable) tr("المهام الطويلة · غير متاحة")
        else if (summary != null) tr("المهام الطويلة · %s", summary) else tr("المهام الطويلة")
    val entry: @Composable () -> Unit = {
        TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.testTag("eagle-long-task-status").why(WhyNot.approval(!enabled))) {
            Text(label)
        }
    }
    val snapshots = tasks.orEmpty()
    if (showRows && snapshots.isNotEmpty()) Column(Modifier.fillMaxWidth()) {
        entry()
        HomeTaskRows(snapshots, onClick)
    } else entry()
}

@Composable
fun LongTasksDialog(focus: String = "", onClose: () -> Unit) {
    val local = LocalContext.current
    val context = local.applicationContext
    val lifecycle = local.componentActivity()?.lifecycle
    val started = rememberTaskSurfaceStarted(lifecycle)
    val scope = rememberCoroutineScope()
    var tasks by remember { mutableStateOf(emptyList<ExecutionStore.Task>()) }
    var goals by remember { mutableStateOf(emptyMap<String, org.ecangi.agent.iaaa.execution.GoalStore.Goal>()) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var readIssue by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    suspend fun refresh() {
        try {
            val storedTasks = withContext(Dispatchers.IO) { ExecutionTasks.store(context).all().reversed() }
            // Collection may resume on a different dispatcher. Publish a single UI snapshot.
            withContext(Dispatchers.Main.immediate) {
                Snapshot.withMutableSnapshot {
                    tasks = storedTasks
                    loaded = true
                    readIssue = false
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            withContext(Dispatchers.Main.immediate) { readIssue = true }
        }
        val storedGoals = withContext(Dispatchers.IO) {
            runCatching { ExecutionTasks.goals(context).all().associateBy { it.id } }.getOrNull()
        }
        if (storedGoals != null) withContext(Dispatchers.Main.immediate) { goals = storedGoals }
    }
    // Keep visible receipts current; avoid overwriting the result of an in-flight owner action.
    LaunchedEffect(busy, started, lifecycle) {
        if (!busy) {
            if (lifecycle == null) refresh()
            else if (started) ExecutionStore.revision.collectLatest { refresh() }
        }
    }

    fun act(task: ExecutionStore.Task, a: LongTaskAction) = scope.launch {
        busy = true
        // The background block returns its message; the screen's state is written back on the screen's own thread.
        val outcome = runCatching { withContext(Dispatchers.IO) {
            var note: String? = null
            val store = ExecutionTasks.store(context)
            when (a) {
                LongTaskAction.APPROVE -> if (TaskRunner.approve(store, task.id, System.currentTimeMillis(), shown = task)) {
                    // He is here: run what he approved now, step by step, until something needs him again.
                    var n = 0
                    while (n++ < 20) {
                        val t = store.get(task.id) ?: break
                        val env = TaskRunner.Env(attended = true, stopped = ScreenPolicy.stopped.get(),
                            now = System.currentTimeMillis(), stopNow = ScreenPolicy.stopped::get)
                        if (TaskRunner.advance(store, t.id, "panel", env, ExecutionTools.executor(context, t, attended = true)) != TaskRunner.Outcome.STEP_DONE) break
                    }
                } else { note = tr("تغيّرت المهمة. راجع التفاصيل الجديدة قبل الموافقة.") }
                LongTaskAction.DENY -> if (!TaskRunner.denyShown(store, task)) {
                    note = tr("تغيّرت المهمة. راجع التفاصيل الجديدة قبل الرفض.")
                }
                LongTaskAction.HAPPENED, LongTaskAction.NOT_HAPPENED -> if (!TaskRunner.resolveUnknown(store, task, happened = a == LongTaskAction.HAPPENED)) {
                    note = tr("تغيّرت نتيجة الخطوة. راجع التفاصيل الجديدة قبل تأكيدها.")
                }
                LongTaskAction.PAUSE -> store.apply(task.id, Event.PAUSE, "paused by the owner")
                LongTaskAction.RESUME -> store.apply(task.id, Event.RESUME, "resumed by the owner")
                LongTaskAction.CANCEL -> store.apply(task.id, Event.CANCEL, "cancelled by the owner")
                LongTaskAction.DELETE -> if (!store.delete(task.id)) note = tr("لا يمكن حذفها الآن: مهمة لاحقة تعتمد عليها، أو هي دليل الخطة الحالية لهدف.")
                LongTaskAction.CONFIRM -> if (!TaskRunner.confirmShownResult(store, task)) {
                    note = tr("تغيّرت نتيجة المهمة. راجع التقرير الجديد قبل تأكيده.")
                }
            }
            ExecutionTasks.schedule(context)
            note
        } }
        outcome.onSuccess { note -> if (note != null) problem = note }
            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; problem = tr("تعذّر تنفيذ الطلب: %s", it.message ?: it.javaClass.simpleName) }
        refresh(); busy = false
    }

    AlertDialog(onDismissRequest = onClose, modifier = Modifier.testTag("eagle-long-task-dialog"), title = { Text(tr("المهام الطويلة")) },
        text = {
            LazyColumn(Modifier.heightIn(max = 460.dp)) {
                problem?.let { item { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.announced()) } }
                if (readIssue) item {
                    Text(tr("تعذّر فتح مخزن المهام. لا قرارات قبل إعادة القراءة بنجاح."))
                    TextButton(onClick = { scope.launch { refresh() } }) { Text(tr("أعد فتح المخزن")) }
                }
                if (loaded && !readIssue && tasks.isEmpty()) item { Text(tr("لا توجد مهام. اطلب من إيجل مهمة على مراحل وستظهر هنا.")) }
                items(if (readIssue) emptyList() else focused(tasks, focus), key = { it.id }) { t ->
                    var receiptsOpen by remember(t.id) { mutableStateOf(false) }
                    Column(Modifier.padding(bottom = 14.dp)) {
                        goals[t.goalId]?.let { g -> Text(tr("🎯 %s — %s · خطة %s", g.text.take(80), goalLabel(g.status), g.version) +
                            (if (t.planVersion != g.version) tr(" (خطة قديمة)") else ""), style = MaterialTheme.typography.labelMedium)
                            if (g.status == org.ecangi.agent.iaaa.execution.GoalStore.Status.REVIEW) TextButton(enabled = !busy && !readIssue, modifier = Modifier.why(WhyNot.first(busy to WhyNot.WORKING, readIssue to tr("تعذّرت قراءة المهام المحفوظة، فلا يتغيّر شيء منها الآن."))), onClick = { scope.launch {
                                withContext(Dispatchers.IO) { runCatching { ExecutionTasks.goals(context).confirm(g.id, g.version, ExecutionTasks.store(context).all()) } }
                                refresh() } }) { Text(tr("نعم، تحقّق الهدف")) } }
                        Text(t.goal + priorityMark(t.priority), style = MaterialTheme.typography.titleSmall)
                        if (!t.state.terminal && !TaskOrder.ready(t, tasks)) Text(tr("تنتظر مهمة قبلها (أو تأكيدك لنتيجتها)"), style = MaterialTheme.typography.bodySmall)
                        Text(longTaskStateLabel(t.state), color = MaterialTheme.colorScheme.primary)
                        TaskBlocker.of(t)?.let { Text(it.words(), Modifier.announced().testTag("eagle-long-task-blocker")) }
                        if (t.state == State.WAITING_FOR_APPROVAL) Text(approvalLine(t))
                        if (t.state == State.OUTCOME_UNKNOWN) t.current?.let { step ->
                            Text(tr("%s (%s)\nالتفاصيل: %s", step.title, step.tool, step.args))
                        }
                        Text(StepVerifier.report(t).lines().drop(1).joinToString("\n"), style = MaterialTheme.typography.bodySmall)
                        val returned = t.steps.filter { it.output.isNotBlank() }
                        if (returned.isNotEmpty()) {
                            TextButton(onClick = { receiptsOpen = !receiptsOpen }) {
                                Text(if (receiptsOpen) tr("إخفاء نتائج الأدوات") else tr("عرض نتائج الأدوات"))
                            }
                            if (receiptsOpen) returned.forEach { step ->
                                val status = if (step.verified == true) tr("نتيجة متحقّق منها")
                                    else tr("مخرجات الأداة، لا تثبت اكتمال الخطوة")
                                Text("${step.title} · $status", style = MaterialTheme.typography.labelMedium)
                                Text(step.output, style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.testTag("eagle-long-task-receipt"))
                            }
                        }
                        t.audit.lastOrNull()?.detail?.takeIf { it.isNotBlank() }?.let { Text(tr("آخر حدث: %s", it), style = MaterialTheme.typography.bodySmall) }
                        Row { longTaskActions(t.state, t.state == State.COMPLETED && !StepVerifier.allVerified(t) && !t.resultConfirmed).forEach { a -> TextButton(enabled = !busy && !readIssue, modifier = Modifier.why(WhyNot.first(busy to WhyNot.WORKING, readIssue to tr("تعذّرت قراءة المهام المحفوظة، فلا يتغيّر شيء منها الآن."))), onClick = { act(t, a) }) { Text(a.label) } } }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(tr("إغلاق")) } })
}
