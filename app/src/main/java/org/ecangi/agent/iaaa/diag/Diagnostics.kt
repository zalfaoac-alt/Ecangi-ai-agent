package org.ecangi.agent.iaaa.diag

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import org.ecangi.agent.BuildConfig
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.execution.ExecutionTasks
import org.ecangi.agent.iaaa.selfimprove.FailureLog
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Phase 5A entry point. Level 0 (Android-native: uncaught-exception capture, ApplicationExitInfo) and level 1–2
 * (deterministic rules over the app's own stores, local correlation). No network, no model call, no automatic sending.
 * Diagnostics never break the app: every call here is fenced, and a failure inside becomes, at most, an incident.
 */
object Diagnostics {
    private const val CAUSES = 20
    private val installed = AtomicBoolean(false)
    @Volatile private var app: Context? = null

    /** Application initialization binds reporting only, without running a check or opening any store. */
    internal fun attachRecorder(context: Context) { app = context.applicationContext }

    internal fun failureHistory(context: Context): ToolFailureHistory {
        DeviceKey.init(context)
        return ToolFailureHistory(File(dir(context), "tool-failures.json"))
    }

    internal suspend fun toolFailed(tool: String, output: String, boundAuditId: String? = null) {
        val session = kotlin.coroutines.coroutineContext
        if (session[org.ecangi.agent.cleanv2.TemporaryChat.Key] != null ||
            SelfCheckBoundary.effectsBlocked(session, boundAuditId)) return
        val context = app ?: return
        runCatching { failureHistory(context).record(tool, output, build, System.currentTimeMillis()) }
    }
    /** "name@sha#N": N = the CI build number, so a newer build can be told from an older or unknown one (F08). */
    val build: String get() = "${BuildConfig.VERSION_NAME}@${BuildConfig.GIT_SHA}#${BuildConfig.BUILD_NUMBER}"

    private fun dir(c: Context) = File(c.filesDir, "diag").also { it.mkdirs() }
    fun store(c: Context): IncidentStore { DeviceKey.init(c); return IncidentStore(File(dir(c), "incidents.json")) }
    private fun prefs(c: Context) = c.getSharedPreferences("eagle_diag", Context.MODE_PRIVATE)

    /** Installed once per process (activity, worker, accessibility service): records a crash, then lets it crash. */
    fun install(context: Context) {
        val app = context.applicationContext.also(::attachRecorder)
        if (!installed.compareAndSet(false, true)) return
        runCatching { prefs(app).let { if (!it.contains("installedAt")) it.edit().putLong("installedAt", System.currentTimeMillis()).apply() } }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { crash(app, thread.name, error) }
            previous?.uncaughtException(thread, error)
        }
        Thread({ runCatching { onStart(app) } }, "eagle-diag-start").apply { isDaemon = true }.start()   // never on the UI thread
    }

    internal fun crashIncident(threadName: String, e: Throwable): Incident {
        val root = generateSequence(e) { it.cause }.take(CAUSES).last()
        // An error wrapped in another one: the place where it began says more than where it was wrapped.
        val frames = Sanitize.frames(root).ifEmpty { Sanitize.frames(e) }
        return Incident(Incident.fingerprint("crash", "uncaught", root.javaClass.name, frames), "crash", "uncaught", Incident.Severity.P1,
            "The app crashed: ${root.javaClass.simpleName}", "no uncaught exception", Sanitize.text(root.message, 200),
            listOf("thread=${Sanitize.text(threadName, 40)}", "exception=${root.javaClass.name}") + frames.map { "at $it" },
            if (frames.isNotEmpty()) Incident.Cause.PROBABLE else Incident.Cause.INSUFFICIENT_EVIDENCE)
    }

    /** A background worker that throws does not stop the app: WorkManager swallows it, so it is written down here. */
    internal fun workerIncident(worker: String, e: Throwable): Incident = crashIncident("worker", e).let { crash ->
        val name = Sanitize.text(worker.substringAfterLast('.'), 60)
        crash.copy(fingerprint = Incident.fingerprint("background", "worker-failed", crash.fingerprint, code = name),
            component = "background", rule = "worker-failed", severity = Incident.Severity.P2,
            title = "Background work failed: $name", expected = "background work ends without an exception",
            evidence = listOf("worker=$name") + crash.evidence.drop(1))
    }

    internal fun workerFailed(c: Context, worker: String, e: Throwable) {
        if (e !is kotlinx.coroutines.CancellationException) runCatching { store(c).record(workerIncident(worker, e), build) }
    }

    private fun crash(c: Context, thread: String, e: Throwable) { store(c).record(crashIncident(thread, e), build) }

    /** At start: new process exits since last time, then the cheap rules. */
    fun onStart(c: Context) {
        if (Build.VERSION.SDK_INT >= 30) runCatching {
            val am = c.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val exits = am.getHistoricalProcessExitReasons(c.packageName, 0, 10).map {
                ExitHistory.Exit(it.reason, it.status, it.timestamp, it.description.orEmpty(), it.pss) }
            val seen = prefs(c).getLong("exitSeen", 0)
            val store = store(c)
            ExitHistory.newFaults(exits, seen).forEach { (e, m) -> store.record(ExitHistory.incident(e, m), build) }
            exits.maxOfOrNull { it.time }?.let { prefs(c).edit().putLong("exitSeen", maxOf(seen, it)).apply() }
        } else prefs(c).edit().putBoolean("exitUnavailable", true).apply()
        runCatching { org.ecangi.agent.iaaa.governance.UpdateCheck.atStart(c) }.getOrNull()?.let { store(c).record(it, build) }
        check(c, daily = false)
    }

    /** Runs the rules; [daily] also records the heartbeat that says the self-check is alive. */
    fun check(c: Context, daily: Boolean) = runCatching {
        val tasks = ExecutionTasks.store(c).all(); val goals = ExecutionTasks.goals(c).all()
        val failures = FailureLog(File(c.filesDir, "improvement_log.json")).all()
        val last = prefs(c).getLong("lastCheck", 0).takeIf { it > 0 }
        val installedAt = prefs(c).getLong("installedAt", 0).takeIf { it > 0 }
        val (ran, found) = IntegrityRules.run(IntegrityRules.Input(tasks, goals, failures, System.currentTimeMillis(), last, installedAt))
        val store = store(c)
        val more = Findings.of(c, daily)
        val all = found + more.incidents
        all.forEach { store.record(it, build) }
        store.recheck(ran + more.ran, all.map { it.fingerprint }.toSet(), build,
            subjects = (tasks.map { it.id } + goals.map { it.id }).toSet(), lineage = BuildLineage.load(c), proven = more.proven)
        if (daily) prefs(c).edit().putString("resources", (Resources.sample(c).map(Resources::line) + more.lines).joinToString("\n")).apply()
        if (daily || last == null) prefs(c).edit().putLong("lastCheck", System.currentTimeMillis()).apply()
    }.onFailure { e -> runCatching { store(c).record(Incident(Incident.fingerprint("diagnostics", "check-failed", e.javaClass.name),
        "diagnostics", "check-failed", Incident.Severity.P3, "The self-check could not run", "the check runs",
        e.javaClass.simpleName, emptyList(), Incident.Cause.UNKNOWN), build) } }

    fun lastCheck(c: Context): Long? = prefs(c).getLong("lastCheck", 0).takeIf { it > 0 }
    fun resources(c: Context): String = prefs(c).getString("resources", null) ?: "Not measured yet (after the first daily check)."
    fun exitCoverage(): Boolean = Build.VERSION.SDK_INT >= 30
}
