package org.ecangi.agent.iaaa.promises

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.MemoryProvider
import org.ecangi.agent.iaaa.cognitive.Lessons
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import java.io.File

/** The one running engine of the app: rounds never overlap, and Stop or the module switch ends them at once. */
internal class CommitmentRuntime private constructor(private val context: Context) {
    val register = PromiseStore(context.filesDir)
    val states = CommitmentStateStore(context.filesDir)
    private val turn = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Set by the module switch itself, so a Stop listener never has to wait for the registry. */
    @Volatile private var moduleOn = false

    init {
        ScreenPolicy.addStopListener { stopped -> if (stopped) halt() else resume() }
    }

    fun switched(on: Boolean) {
        moduleOn = on
        if (on) resume() else halt()
    }

    /** The owner's Stop, or the module switched off. Queued and running work ends and is never picked up again. */
    private fun halt() {
        CommitmentWorker.cancel(context)
        CommitmentAlerts.withdraw(context)
    }

    /** Only after the owner himself lifted Stop or switched the module on. */
    private fun resume() {
        val settings = states.load().settings
        if (moduleOn && !ScreenPolicy.stopped.get() && !states.readable()) {
            CommitmentAlerts(context).trouble(setOf(CommitmentHealth.Problem.CHOICES_UNREADABLE))
        }
        if (moduleOn && settings.on && !ScreenPolicy.stopped.get()) CommitmentWorker.schedule(context, settings)
        else CommitmentWorker.cancel(context)
    }

    private suspend fun engine(run: suspend (CommitmentEngine) -> Unit) = withContext(Dispatchers.IO) {
        val registry = ModuleRegistry.forApp(context)
        val lease = PromisePublication.admit(registry, CommitmentModule.ID) {
            ModuleRegistry.activeOrNull() === registry
        }
        if (lease == null || MemoryBackup.restorePending(context)) return@withContext
        val active = { lease.active() && !MemoryBackup.restorePending(context) }
        turn.withLock {
            ScreenPolicy.stoppable {
                run(CommitmentEngine(CommitmentWork(register, states, CommitmentAndroidPorts(context, registry),
                    lease, active)))
            }
        }
    }

    suspend fun round(arrived: Boolean) = engine { it.round(arrived) }

    /** A search the owner asks for himself; the same round, without waiting for its time. */
    fun roundNow(): Job = scope.launch {
        states.change { it.copy(lastSearch = 0) }
        round(false)
    }

    /** A WhatsApp Business conversation he just opened. It is compared and read once, never stored by this engine. */
    fun offer(thread: SourceThread) {
        val grant = states.grant(CommitmentSource.WHATSAPP) ?: return
        scope.launch {
            engine { it.read(thread, grant) }
            if (grant.holds) states.change {
                it.report(CommitmentSource.WHATSAPP, SourceOutcome.PARTIAL, System.currentTimeMillis(),
                    thread.texts.size)
            }
        }
    }

    fun configure(edit: (CommitmentSettings) -> CommitmentSettings): CommitmentSettings {
        // The engine publishes under this lock: what he takes back is not published a moment later.
        val saved = synchronized(ScreenPolicy) { states.change { it.copy(settings = edit(it.settings)) } }.settings
        resume()
        return saved
    }

    /** His decision about one commitment; false when it is no longer there. */
    suspend fun decide(id: String, decision: CommitmentOwner.Decision): Boolean = withContext(Dispatchers.IO) {
        var before: PromiseRecord? = null
        register.update(PromisePublication.ownerDecision) { rows ->
            before = rows.firstOrNull { it.id == id }
            rows.map { if (it.id == id) CommitmentOwner.decide(it, decision) else it }
        }
        before?.let { learn(it, decision.action) }
        before != null
    }

    /** A correction goes to Eagle's one learning store, where the owner can see it and cancel it. */
    private suspend fun learn(row: PromiseRecord, action: CommitmentOwner.Action) {
        val lesson = CommitmentLessons.of(row, action)
        if (lesson == null || !states.load().settings.learn) return
        val memory = MemoryProvider.getOrInit { File(context.filesDir, "sovereign_memory.json") }
        memory.remember(Lessons.key(lesson), Lessons.value(lesson, Lessons.Kind.CORRECTION, Lessons.Basis.INFERRED,
            "pressed ${action.name} on a commitment"))
    }

    companion object {
        @Volatile private var instance: CommitmentRuntime? = null

        @Synchronized fun get(context: Context): CommitmentRuntime =
            instance ?: CommitmentRuntime(context.applicationContext).also { instance = it }
    }
}
