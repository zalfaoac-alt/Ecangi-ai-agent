package org.ecangi.agent.voice.live

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.ecangi.agent.iaaa.execution.TaskLifecycle
import org.ecangi.agent.iaaa.execution.TaskPhase

/**
 * Service-lifetime tasks, independent of the synchronous Live function response.
 * Ordered core actions share one lane; explicit public research has a separate
 * read-only lane. Temporary voice tasks/results are not persisted.
 */
internal class LiveTaskBroker(
    private val scope: CoroutineScope,
    private val quickWaitMs: Long = 1200,
    private val executionTimeoutMs: Long = 600_000,
    private val maxActive: Int = 8,
    private val maxRecords: Int = 32
) {
    private enum class State { QUEUED, RUNNING, CANCELLING, COMPLETED, FAILED, CANCELLED, TIMED_OUT }
    private class Entry(val id: Long, val request: String) {
        var state = State.QUEUED
        var localResult: String? = null
        var background = false
        var job: Job? = null
        val done = CompletableDeferred<EagleLiveBridge.Result>()
    }
    private val entries = linkedMapOf<Long, Entry>()
    private val coreLane = Mutex()
    private val researchLane = Mutex()
    private var nextId = 0L
    private var closed = false
    private val mutableSummary = MutableStateFlow("")
    val summary = mutableSummary.asStateFlow()
    private val mutableRows = MutableStateFlow<List<LiveTaskRow>>(emptyList())
    val rows = mutableRows.asStateFlow()

    init { require(quickWaitMs > 0 && executionTimeoutMs > 0 && maxActive > 0 && maxRecords >= maxActive) }

    private fun fixed(status: String, text: String) =
        EagleLiveBridge.Result(text, text, safeActionStatus = text, status = status)

    private fun status(e: Entry): EagleLiveBridge.Result {
        val title = "المهمة رقم " + e.id
        return when (e.state) {
            State.QUEUED -> fixed("QUEUED", "تم قبول " + title + " في قائمة التنفيذ، ولم تبدأ بعد. يمكنك متابعة المحادثة.")
            State.RUNNING -> fixed("RUNNING", title + " قيد التنفيذ ولم تكتمل بعد. يمكنك متابعة المحادثة.")
            State.CANCELLING -> fixed("CANCELLING", "طلب إلغاء " + title + " قيد المعالجة. لا يعني ذلك التراجع عن إجراء سابق.")
            State.CANCELLED -> fixed("CANCELLED", "توقف تنفيذ " + title + ". لا يعني ذلك التراجع عن إجراء سابق.")
            State.TIMED_OUT -> fixed("TIMEOUT", "انتهت مهلة " + title + " ولم يتم تأكيد اكتمالها.")
            State.FAILED -> fixed("CORE_UNAVAILABLE", "تعذر إكمال " + title + ". لم يتم تأكيد نجاحها.")
            State.COMPLETED -> error("Completed tasks use their separately authorized result")
        }
    }

    @Synchronized private fun publish() {
        mutableRows.value = entries.values.map { entry ->
            LiveTaskRow(entry.id, entry.request, entry.state.name,
                if (entry.state == State.COMPLETED) entry.localResult else null, entry.background)
        }
        val active = entries.values.count { !it.done.isCompleted }
        val last = entries.values.lastOrNull()
        // The shared phase decides the wording (TaskLifecycle), so voice and the other engines mean the same by a state.
        mutableSummary.value = if (last == null) "" else
            "المهام النشطة: " + active + " | المهمة رقم " + last.id + ": " + when {
                last.state == State.CANCELLING -> "جارٍ الإلغاء"
                last.state == State.TIMED_OUT -> "انتهت المهلة"
                else -> when (TaskLifecycle.ofVoice(last.state.name)) {
                    TaskPhase.REGISTERED -> "في الانتظار"
                    TaskPhase.RUNNING -> "قيد التنفيذ"
                    TaskPhase.GOAL_DONE -> "انتهت المعالجة — النتيجة في إيجل"
                    TaskPhase.CANCELLED -> "توقفت"
                    else -> "تعذر إكمالها"
                }
            }
    }

    @Synchronized private fun finish(e: Entry, state: State, answer: EagleLiveBridge.Result? = null) {
        if (e.done.isCompleted) return
        e.state = if (e.state == State.CANCELLING) State.CANCELLED else state
        if (e.state == State.COMPLETED) e.localResult = answer?.written
        e.done.complete(if (e.state == State.COMPLETED) requireNotNull(answer) else status(e))
        publish()
    }

    @Synchronized private fun register(question: String, independent: Boolean, execute: suspend () -> EagleLiveBridge.Result): Entry? {
        if (closed || entries.values.count { !it.done.isCompleted } >= maxActive) return null
        while (entries.size >= maxRecords) {
            val expired = entries.values.firstOrNull { it.done.isCompleted } ?: return null
            entries.remove(expired.id)
        }
        val entry = Entry(++nextId, question)
        entries[entry.id] = entry
        val lane = if (independent) researchLane else coreLane
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                lane.withLock {
                    currentCoroutineContext().ensureActive()
                    synchronized(this@LiveTaskBroker) {
                        if (entry.state == State.CANCELLING) throw CancellationException("Task cancelled")
                        entry.state = State.RUNNING
                        publish()
                    }
                    val result = withTimeout(executionTimeoutMs) { execute() }
                    currentCoroutineContext().ensureActive()
                    finish(entry, if (result.failed) State.FAILED else State.COMPLETED, result)
                }
            } catch (_: TimeoutCancellationException) {
                finish(entry, State.TIMED_OUT)
            } catch (e: CancellationException) {
                finish(entry, State.CANCELLED)
                throw e
            } catch (_: Exception) {
                finish(entry, State.FAILED)
            }
        }
        entry.job = job
        job.invokeOnCompletion { cause ->
            if (cause != null) finish(entry, if (cause is CancellationException) State.CANCELLED else State.FAILED)
        }
        publish()
        job.start()
        return entry
    }

    @Synchronized private fun lookup(id: Long?): Entry? =
        if (id == null) entries.values.lastOrNull() else entries[id]

    @Synchronized private fun cancel(e: Entry): EagleLiveBridge.Result? {
        if (e.done.isCompleted)
            return fixed("TASK_TERMINAL", "المهمة رقم " + e.id + " ليست نشطة. لم يتم التراجع عن أي إجراء سابق.")
        e.state = State.CANCELLING
        publish()
        e.job?.cancel(CancellationException("Owner cancelled task " + e.id))
        return if (e.done.isCompleted) null else status(e)
    }

    private suspend fun snapshot(e: Entry, background: Boolean = false): EagleLiveBridge.Result {
        val pending = synchronized(this) {
            if (e.done.isCompleted) null else {
                if (background && !e.background) { e.background = true; publish() }
                status(e)
            }
        }
        return pending ?: e.done.await()
    }

    /** Invoke only after exact owner utterance has been verified or locally confirmed. */
    suspend fun dispatch(question: String, executeCore: suspend (String) -> EagleLiveBridge.Result,
                         executePublicResearch: (suspend (String) -> EagleLiveBridge.Result)? = null): EagleLiveBridge.Result {
        when (val command = parse(question)) {
            is Command.Status -> {
                val entry = lookup(command.id) ?: return fixed("TASK_NOT_FOUND", "لا توجد مهمة بهذا الرقم في الجلسة الحالية.")
                return snapshot(entry)
            }
            is Command.Cancel -> {
                val entry = lookup(command.id) ?: return fixed("TASK_NOT_FOUND", "لا توجد مهمة بهذا الرقم في الجلسة الحالية.")
                return cancel(entry) ?: snapshot(entry)
            }
            Command.Request -> Unit
        }
        val independent = executePublicResearch != null && isExplicitPublicResearch(question)
        val entry = register(question, independent) {
            if (independent) requireNotNull(executePublicResearch).invoke(question) else executeCore(question)
        } ?: return fixed("QUEUE_FULL", "لم يتم قبول الطلب: قائمة المهام ممتلئة أو الجلسة متوقفة.")
        return try {
            withTimeoutOrNull(quickWaitMs) { entry.done.await() } ?: snapshot(entry, background = true)
        } catch (e: CancellationException) {
            // Server cancellation before acknowledgement must not silently leave a job running.
            cancel(entry)
            throw e
        }
    }

    @Synchronized fun close() {
        closed = true
        entries.values.filterNot { it.done.isCompleted }.forEach { cancel(it) }
        entries.clear()
        publish()
    }

    private sealed interface Command {
        data class Status(val id: Long?) : Command
        data class Cancel(val id: Long) : Command
        data object Request : Command
    }
    companion object {
        private val statusPattern = Regex("^(?:ما |اعرض |اخبرني ب)?(?:حالة|نتيجة) المهمة(?: رقم ([\\p{Nd}]{1,10}))?$")
        private val cancelPattern = Regex("^(?:الغ|الغي|اوقف) المهمة رقم ([\\p{Nd}]{1,10})$")
        private val enStatus = Regex("^(?:show |what is the )?(?:status|result) of task(?: ([0-9]{1,10}))?$")
        private val enCancel = Regex("^cancel task ([0-9]{1,10})$")
        private fun number(s: String): Long? = s.takeIf { it.isNotEmpty() }
            ?.map { Character.digit(it, 10) }?.joinToString("")?.toLongOrNull()?.takeIf { it > 0 }

        private fun parse(question: String): Command {
            val q = LiveVoiceAuthority.normalize(question)
            (statusPattern.matchEntire(q) ?: enStatus.matchEntire(q))?.let {
                val raw = it.groupValues[1]
                return if (raw.isEmpty()) Command.Status(null)
                    else number(raw)?.let { id -> Command.Status(id) } ?: Command.Request
            }
            (cancelPattern.matchEntire(q) ?: enCancel.matchEntire(q))?.let {
                number(it.groupValues[1])?.let { id -> return Command.Cancel(id) }
            }
            return Command.Request
        }

        /** Explicit public research only; never infer write-safe execution from model output. */
        internal fun isExplicitPublicResearch(question: String): Boolean {
            val q = LiveVoiceAuthority.normalize(question)
            return q.startsWith("ابحث في الخلفية عن ") ||
                q.startsWith("ابحث في المصادر العامة عن ") ||
                q.startsWith("research in the background about ") ||
                q.startsWith("research public sources about ")
        }
    }
}
