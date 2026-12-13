package org.ecangi.agent.e2e

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.FrameMetrics
import android.view.Window
import androidx.compose.runtime.Recomposer
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.iaaa.deepmemory.SecretFilter
import java.io.File
import java.util.UUID

/** Dedicated to the synthetic Stop test. Captures evidence before Activity disposal, without retrying it. */
internal object StopFailureEvidence {
    const val TEST = "stopDuringPendingModelRequestNeverShowsLaterAnswer"
    private const val TAG = "EagleStopEvidence"
    private const val MAX_FRAMES = 600
    private class Session(val id: String = UUID.randomUUID().toString()) {
        val timeline = mutableListOf<String>()
        val frames = ArrayDeque<String>()
        var omittedFrames = 0
        var failed = false
    }

    private var current: Session? = null

    fun begin() {
        current = Session().also { Log.i(TAG, "BEGIN ${it.id}") }
    }

    fun attach(window: Window): AutoCloseable? {
        val s = current ?: return null
        val observer = Window.OnFrameMetricsAvailableListener { _, frame, dropped ->
            val row = "${frame.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP)}\t" +
                "${frame.getMetric(FrameMetrics.TOTAL_DURATION)}\t" +
                "${frame.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION)}\t$dropped"
            synchronized(s.frames) {
                if (s.frames.size == MAX_FRAMES) { s.frames.removeFirst(); s.omittedFrames++ }
                s.frames.addLast(row)
            }
        }
        return try {
            window.addOnFrameMetricsAvailableListener(observer, Handler(Looper.getMainLooper()))
            AutoCloseable { window.removeOnFrameMetricsAvailableListener(observer) }
        } catch (e: RuntimeException) {
            mark("frame_observer_unavailable:${e.javaClass.simpleName}")
            null
        }
    }

    fun <T> around(label: String, block: () -> T): T {
        mark("${label}_begin")
        try { return block() } finally { mark("${label}_end") }
    }

    private fun mark(label: String) {
        val s = current ?: return
        val recompositions = Recomposer.runningRecomposers.value.sortedBy { System.identityHashCode(it) }
            .joinToString(",") { "${System.identityHashCode(it)}:${it.changeCount}" }
        s.timeline += "${SystemClock.elapsedRealtimeNanos()}\t$label\t$recompositions"
    }

    fun failure(error: Throwable, semantics: (() -> String)? = null) {
        val s = current ?: return
        if (s.failed) return
        s.failed = true
        Log.i(TAG, "FAIL ${s.id}")
        mark("exception")
        try {
            val app = InstrumentationRegistry.getInstrumentation().targetContext
            val root = requireNotNull(app.getExternalFilesDir("ignacio-ui-screenshots"))
            val out = File(root, "stop-failure-${s.id}").apply { check(mkdirs() || isDirectory) }
            File(out, "exception.txt").writeText(SecretFilter.mask(error.stackTraceToString()))
            File(out, "timing.tsv").writeText("mono_ns\tstage\trecomposer_identity:change_count\n" +
                s.timeline.joinToString("\n", postfix = "\n"))
            val frames = synchronized(s.frames) {
                "older_frames_omitted=${s.omittedFrames}\nintended_vsync_ns\ttotal_ns\tmeasure_layout_ns\tdropped_callbacks\n" +
                    s.frames.joinToString("\n", postfix = "\n")
            }
            File(out, "frames.tsv").writeText(frames)
            val tree = try { semantics?.invoke() ?: "UNAVAILABLE: test body did not reach a live Compose root" }
                catch (e: Exception) { "UNAVAILABLE: ${e.javaClass.name}\n" + SecretFilter.mask(e.stackTraceToString()) }
            File(out, "compose-semantics.txt").writeText(tree)
        } catch (e: Exception) {
            Log.w(TAG, "CAPTURE_ERROR ${s.id} ${e.javaClass.name}")
            error.addSuppressed(e)
        }
    }

    fun finish() {
        current?.let { Log.i(TAG, "END ${it.id}") }
        current = null
    }
}
