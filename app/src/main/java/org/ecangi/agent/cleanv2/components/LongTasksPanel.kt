package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.unit.dp
import org.ecangi.agent.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.execution.ExecutionPolicy
import org.ecangi.agent.iaaa.execution.ExecutionStore
import org.ecangi.agent.iaaa.execution.ExecutionTasks
import org.ecangi.agent.iaaa.execution.ExecutionTools
import org.ecangi.agent.iaaa.execution.StepVerifier
import org.ecangi.agent.iaaa.execution.TaskMachine.Event
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.ecangi.agent.iaaa.execution.TaskOrder
import org.ecangi.agent.iaaa.execution.TaskRunner
import org.ecangi.agent.iaaa.screen.ScreenPolicy

/** What the owner may press for a task in each state (pure, tested). */
enum class LongTaskAction(val label: String) {
    APPROVE("موافقة وتنفيذ"), DENY("رفض"), PAUSE("إيقاف مؤقت"), RESUME("استئناف"), CANCEL("إلغاء"), DELETE("حذف"),
    HAPPENED("حصلت فعلاً، أكمل"), NOT_HAPPENED("لم تحصل، أعِدها"), CONFIRM("النتيجة صحيحة، تابع")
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
    State.CREATED, State.PLANNED -> "خطة جاهزة"; State.WAITING_FOR_APPROVAL -> "تنتظر موافقتك"; State.QUEUED -> "بالدور"
    State.RUNNING -> "قيد التنفيذ"; State.WAITING_FOR_RESOURCE -> "تنتظر الإنترنت أو الخدمة"; State.RETRYING -> "ستُعاد المحاولة"
    State.PAUSED -> "متوقفة"; State.VERIFYING -> "قيد التحقق"; State.COMPLETED -> "اكتملت (انظر ✓ و? لكل خطوة)"
    State.FAILED -> "توقفت"; State.CANCELLED -> "أُلغيت"
    State.OUTCOME_UNKNOWN -> "انقطعت خطوة أثناء تنفيذها: تحقّق إن حصلت"
}

fun priorityMark(p: Int) = when (p) { TaskOrder.HIGH -> " ⬆ عاجلة"; TaskOrder.LOW -> " ⬇ غير عاجلة"; else -> "" }

fun goalLabel(s: org.ecangi.agent.iaaa.execution.GoalStore.Status) = when (s) {
    org.ecangi.agent.iaaa.execution.GoalStore.Status.ACTIVE -> "جارٍ"; org.ecangi.agent.iaaa.execution.GoalStore.Status.DONE -> "تحقّق"
    org.ecangi.agent.iaaa.execution.GoalStore.Status.OVERDUE -> "فات موعده"; org.ecangi.agent.iaaa.execution.GoalStore.Status.STOPPED -> "توقّف"
    org.ecangi.agent.iaaa.execution.GoalStore.Status.REVIEW -> "انتهت الخطة — هل تحقّق الهدف؟"
}

/** The step he is asked about, with what approving it allows (from ExecutionPolicy, never from the model). */
fun approvalLine(task: ExecutionStore.Task): String {
    val s = task.current ?: return ""
    val what = when (ExecutionPolicy.levelOf(s.tool)) {
        ExecutionPolicy.Level.REVERSIBLE -> "موافقة واحدة لكل الخطوات القابلة للتراجع في هذه المهمة"
        ExecutionPolicy.Level.PER_OPERATION -> "موافقة لهذه العملية فقط"
        else -> "يحتاج وجودك على الهاتف"
    }
    // A grouped approval must show the actual arguments of every remaining reversible operation it covers.
    val covered = if (ExecutionPolicy.levelOf(s.tool) == ExecutionPolicy.Level.REVERSIBLE)
        task.steps.withIndex().filter { it.index >= task.next &&
            ExecutionPolicy.levelOf(it.value.tool) == ExecutionPolicy.Level.REVERSIBLE }
    else listOf(IndexedValue(task.next, s))
    return covered.joinToString("\n") { (index, step) ->
        "الخطوة ${index + 1}: ${step.title} (${step.tool}) — $what\nالتفاصيل كاملة: ${step.args}"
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
            it.approvals > 0 -> stringResource(R.string.eagle_chat_long_approval, it.approvals)
            it.uncertain > 0 -> stringResource(R.string.eagle_chat_long_verify, it.uncertain)
            it.active > 0 -> stringResource(R.string.eagle_chat_long_active, it.active)
            it.results > 0 -> stringResource(R.string.eagle_chat_long_finished, it.results)
            else -> null
        }
    }
    val label = if (unavailable) stringResource(R.string.eagle_chat_long_unavailable)
        else if (summary != null) stringResource(R.string.eagle_chat_long_summary, summary) else stringResource(R.string.eagle_chat_long_title)
    val entry: @Composable () -> Unit = {
        TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.testTag("eagle-long-task-status")) {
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
fun LongTasksDialog(onClose: () -> Unit) {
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
    SideEffect {
        android.util.Log.i("EagleD0TaskRead", "render started=$started lifecycle=${lifecycle?.currentState} loaded=$loaded count=${tasks.size} error=$readIssue")
    }
    suspend fun refresh() {
        android.util.Log.i("EagleD0TaskRead", "read begin revision=${ExecutionStore.revision.value}")
        try {
            val storedTasks = withContext(Dispatchers.IO) { ExecutionTasks.store(context).all().reversed() }
            android.util.Log.i("EagleD0TaskRead", "read returned count=${storedTasks.size} completed=${storedTasks.count { it.state == State.COMPLETED }}")
            // Collection may resume on a different dispatcher. Publish a single UI snapshot.
            withContext(Dispatchers.Main.immediate) {
                check(android.os.Looper.myLooper() == android.os.Looper.getMainLooper())
                Snapshot.withMutableSnapshot {
                    tasks = storedTasks
                    loaded = true
                    readIssue = false
                }
                android.util.Log.i("EagleD0TaskRead", "published count=${storedTasks.size} onMain=true")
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
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { source, event ->
            android.util.Log.i("EagleD0TaskRead", "lifecycle $event => ${source.lifecycle.currentState}")
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    // Keep visible receipts current; avoid overwriting the result of an in-flight owner action.
    LaunchedEffect(busy, started, lifecycle) {
        android.util.Log.i("EagleD0TaskRead", "effect busy=$busy started=$started owner=${lifecycle?.currentState} context=${local.javaClass.simpleName}")
        if (!busy) {
            if (lifecycle == null) refresh()
            else if (started) ExecutionStore.revision.collectLatest { refresh() }
        }
    }

    fun act(task: ExecutionStore.Task, a: LongTaskAction) = scope.launch {
        busy = true
        runCatching { withContext(Dispatchers.IO) {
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
                } else { problem = "تغيّرت المهمة. راجع التفاصيل الجديدة قبل الموافقة." }
                LongTaskAction.DENY -> if (!TaskRunner.denyShown(store, task)) {
                    problem = "تغيّرت المهمة. راجع التفاصيل الجديدة قبل الرفض."
                }
                LongTaskAction.HAPPENED, LongTaskAction.NOT_HAPPENED -> if (!TaskRunner.resolveUnknown(store, task, happened = a == LongTaskAction.HAPPENED)) {
                    problem = "تغيّرت نتيجة الخطوة. راجع التفاصيل الجديدة قبل تأكيدها."
                }
                LongTaskAction.PAUSE -> store.apply(task.id, Event.PAUSE, "paused by the owner")
                LongTaskAction.RESUME -> store.apply(task.id, Event.RESUME, "resumed by the owner")
                LongTaskAction.CANCEL -> store.apply(task.id, Event.CANCEL, "cancelled by the owner")
                LongTaskAction.DELETE -> if (!store.delete(task.id)) problem = "لا يمكن حذفها الآن: مهمة لاحقة تعتمد عليها، أو هي دليل الخطة الحالية لهدف."
                LongTaskAction.CONFIRM -> if (!TaskRunner.confirmShownResult(store, task)) {
                    problem = "تغيّرت نتيجة المهمة. راجع التقرير الجديد قبل تأكيده."
                }
            }
            ExecutionTasks.schedule(context)
        } }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; problem = "تعذّر تنفيذ الطلب: ${it.message ?: it.javaClass.simpleName}" }
        refresh(); busy = false
    }

    AlertDialog(onDismissRequest = onClose, modifier = Modifier.testTag("eagle-long-task-dialog"), title = { Text(stringResource(R.string.eagle_chat_long_title)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 460.dp).testTag("eagle-d0-task-viewport").onGloballyPositioned { coords ->
                android.util.Log.i("EagleD0TaskRead", "viewport size=${coords.size} attached=${coords.isAttached} rows=${tasks.size}")
            }) {
                problem?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
                if (readIssue) item {
                    Text("تعذّر فتح مخزن المهام. لا قرارات قبل إعادة القراءة بنجاح.")
                    TextButton(onClick = { scope.launch { refresh() } }) { Text("أعد فتح المخزن") }
                }
                if (loaded && !readIssue && tasks.isEmpty()) item { Text("لا توجد مهام. اطلب من إيجل مهمة على مراحل وستظهر هنا.") }
                items(if (readIssue) emptyList() else tasks, key = { it.id }) { t ->
                    var receiptsOpen by remember(t.id) { mutableStateOf(false) }
                    Column(Modifier.padding(bottom = 14.dp)) {
                        goals[t.goalId]?.let { g -> Text("🎯 ${g.text.take(80)} — ${goalLabel(g.status)} · خطة ${g.version}" +
                            (if (t.planVersion != g.version) " (خطة قديمة)" else ""), style = MaterialTheme.typography.labelMedium)
                            if (g.status == org.ecangi.agent.iaaa.execution.GoalStore.Status.REVIEW) TextButton(enabled = !busy && !readIssue, onClick = { scope.launch {
                                withContext(Dispatchers.IO) { runCatching { ExecutionTasks.goals(context).confirm(g.id, g.version, ExecutionTasks.store(context).all()) } }
                                refresh() } }) { Text("نعم، تحقّق الهدف") } }
                        Text(t.goal + priorityMark(t.priority), style = MaterialTheme.typography.titleSmall)
                        if (!t.state.terminal && !TaskOrder.ready(t, tasks)) Text("تنتظر مهمة قبلها (أو تأكيدك لنتيجتها)", style = MaterialTheme.typography.bodySmall)
                        Text(longTaskStateLabel(t.state), color = MaterialTheme.colorScheme.primary)
                        if (t.state == State.WAITING_FOR_APPROVAL) Text(approvalLine(t))
                        if (t.state == State.OUTCOME_UNKNOWN) t.current?.let { step ->
                            Text("${step.title} (${step.tool})\nالتفاصيل: ${step.args}")
                        }
                        Text(StepVerifier.report(t).lines().drop(1).joinToString("\n"), style = MaterialTheme.typography.bodySmall)
                        val returned = t.steps.filter { it.output.isNotBlank() }
                        if (returned.isNotEmpty()) {
                            TextButton(onClick = { receiptsOpen = !receiptsOpen }) {
                                Text(if (receiptsOpen) "إخفاء نتائج الأدوات" else "عرض نتائج الأدوات")
                            }
                            if (receiptsOpen) returned.forEach { step ->
                                val status = if (step.verified == true) "نتيجة متحقّق منها"
                                    else "مخرجات الأداة، لا تثبت اكتمال الخطوة"
                                Text("${step.title} · $status", style = MaterialTheme.typography.labelMedium)
                                Text(step.output, style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.testTag("eagle-long-task-receipt"))
                            }
                        }
                        t.audit.lastOrNull()?.detail?.takeIf { it.isNotBlank() }?.let { Text("آخر حدث: $it", style = MaterialTheme.typography.bodySmall) }
                        Row { longTaskActions(t.state, t.state == State.COMPLETED && !StepVerifier.allVerified(t) && !t.resultConfirmed).forEach { a -> TextButton(enabled = !busy && !readIssue, onClick = { act(t, a) }) { Text(a.label) } } }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("إغلاق") } })
}
