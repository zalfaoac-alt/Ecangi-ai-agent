package org.ecangi.agent.iaaa.perf

import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.database.sqlite.SQLiteDatabase
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import org.ecangi.agent.iaaa.diag.Diagnostics
import org.ecangi.agent.iaaa.diag.Sanitize
import java.io.File
import java.time.LocalDate

/**
 * Measures Eagle while its window is open: how long it takes to open, slow and frozen frames, late touches, and the
 * place of every freeze. Nothing runs while the window is closed. The counts are kept in memory and written when he
 * leaves, away from the screen's thread.
 */
internal object PaceWatch {
    private val main = Handler(Looper.getMainLooper())
    private val worker by lazy { HandlerThread("eagle-pace").apply { start() } }
    private val back by lazy { Handler(worker.looper) }
    private var clock: StartupClock? = null
    private val seen = PaceTally()
    @Volatile private var watching: Thread? = null

    fun log(context: Context) = PaceLog(File(File(context.filesDir, "diag"), PaceLog.NAME), Diagnostics.build)

    /** Once, when the process is created. */
    fun install(context: Context) {
        val app = context.applicationContext
        clock = StartupClock(Process.getStartUptimeMillis(), SystemClock::uptimeMillis)
        main.post { clock?.processReady() }
        val phone = app.getSystemService(ActivityManager::class.java)
        MemoryRoom.free = {
            ActivityManager.MemoryInfo().also(phone::getMemoryInfo).let { (it.availMem - it.threshold).coerceAtLeast(0) }
        }
        MemoryRoom.onShortage { SQLiteDatabase.releaseMemory() }
        app.registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
            @Deprecated("Deprecated in Java") override fun onLowMemory() = trimmed(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
            override fun onTrimMemory(level: Int) = trimmed(level)
        })
    }

    /** Everything that can be read again is given back; only a phone that is short now counts as a shortage. */
    private fun trimmed(level: Int) {
        if (MemoryRoom.isShortage(level)) seen.shortage()
        back.post { MemoryRoom.release() }
    }

    /** Newer Android versions no longer tell an open app that memory is short, so it is asked while it is open. */
    private fun shortNow(phone: ActivityManager, before: Boolean): Boolean {
        val short = ActivityManager.MemoryInfo().also(phone::getMemoryInfo).lowMemory
        if (short && !before) trimmed(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        return short
    }

    fun created() { clock?.windowCreated() }

    /** The chat is drawn and he can write. */
    fun usable(activity: Activity) {
        clock?.usable()?.let(seen::started)
        activity.reportFullyDrawn()
    }

    fun touched(waitedMs: Long) = seen.touched(waitedMs)

    private val frames = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
        if (metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 0L)
            seen.frame(metrics.getMetric(FrameMetrics.TOTAL_DURATION) / NANOS)
    }

    fun shown(activity: Activity) {
        activity.window.addOnFrameMetricsAvailableListener(frames, back)
        val watch = FreezeWatch(ask = { main.post(it) }, where = ::mainPlace, found = seen::froze)
        watching = Thread({
            val me = Thread.currentThread()
            val phone = activity.applicationContext.getSystemService(ActivityManager::class.java)
            var short = false
            while (watching === me) {
                watch.round { watching === me }
                short = shortNow(phone, short)
                runCatching { Thread.sleep(EVERY_MS) }
            }
        }, "eagle-freeze-watch").apply { isDaemon = true; start() }
    }

    fun hidden(activity: Activity) {
        watching = null
        clock?.left()
        runCatching { activity.window.removeOnFrameMetricsAvailableListener(frames) }
        val app = activity.applicationContext
        back.post { save(app) }
    }

    /** Writes what was counted; what could not be written stays counted for the next time. */
    fun save(context: Context) {
        val more = seen.take()
        val log = log(context)
        if (more != PaceDay() && !log.add(LocalDate.now(), more)) seen.back(more)
        PhoneUseReader.read(context)?.let { log.used(LocalDate.now(), it) }
    }

    /** Eagle's own lines first; without one, the top of the stack still says what the thread waits for. */
    private fun mainPlace(): List<String> {
        val stack = Looper.getMainLooper().thread.stackTrace
        val mine = Sanitize.frames(Throwable().apply { stackTrace = stack })
        return mine.ifEmpty { stack.take(TOP).map { "${it.className.substringAfterLast('.')}.${it.methodName}" } }
    }

    private const val NANOS = 1_000_000L
    private const val EVERY_MS = 500L
    private const val TOP = 4
}
