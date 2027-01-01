package org.ecangi.agent.iaaa.screen

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.learning.LearningPermit

/**
 * The notice of the overlay, from [start] to [end], on the main thread. It says what is true now ([StopNotice]) and is
 * asked again whenever Stop, its saving or the last save changes, so "not finished" leaves when it has finished.
 */
internal class StopNoticeLine(private val view: TextView) {
    companion object { const val NOTICE_MILLIS = 12_000L }

    private val main = Handler(Looper.getMainLooper())
    private var watching: Job? = null

    fun start() {
        watching = CoroutineScope(Dispatchers.Main).launch {
            merge(LearningPermit.unresolved, ScreenPolicy.ownerStopDurable).collect { say() }
        }
    }

    fun say() {
        val notices = StopNotice.of(ScreenPolicy.stopped.get(), ScreenPolicy.ownerStopDurable.value,
            LearningPermit.unresolved.value)
        main.removeCallbacksAndMessages(view)
        view.text = notices.joinToString("\n", transform = ::sentence)
        view.visibility = if (notices.isEmpty()) View.GONE else View.VISIBLE
        if (notices.isNotEmpty() && StopNotice.FINISHING !in notices)
            main.postAtTime({ view.visibility = View.GONE }, view, SystemClock.uptimeMillis() + NOTICE_MILLIS)
    }

    fun end() {
        watching?.cancel()
        main.removeCallbacksAndMessages(view)
    }

    private fun sentence(notice: StopNotice): String = when (notice) {
        StopNotice.STOPPED -> EagleOverlay.STOPPED_LABEL
        StopNotice.NOT_SAVED -> view.context.getString(R.string.drawer_stop_storage_failed)
        StopNotice.FINISHING -> view.context.getString(R.string.drawer_stop_finishing)
    }
}
