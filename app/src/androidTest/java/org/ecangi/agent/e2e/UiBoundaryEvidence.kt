package org.ecangi.agent.e2e

import android.app.Activity
import android.os.SystemClock
import android.util.Log
import android.view.WindowInsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Diagnostic only, after failure: never log text, pixel data, identities or credentials. */
internal object UiBoundaryEvidence {
    private const val TAG = "EAGLE_UI_BOUNDARY"
    fun outcome(label: String, started: Long, failure: Throwable?, activity: Activity, topology: () -> String) {
        Log.i(TAG, "OUTCOME case=$label elapsedMs=${SystemClock.elapsedRealtime() - started} type=${failure?.javaClass?.simpleName ?: "PASS"}")
        if (failure == null) return
        runCatching {
            val ready = CountDownLatch(1)
            activity.runOnUiThread {
                try {
                    val view = activity.window.decorView
                    val insets = view.rootWindowInsets
                    val ime = insets?.getInsets(WindowInsets.Type.ime())
                    Log.i(TAG, "WINDOW case=$label width=${view.width} height=${view.height} focus=${view.hasWindowFocus()} " +
                        "imeVisible=${insets?.isVisible(WindowInsets.Type.ime())} imeBottom=${ime?.bottom}")
                } finally { ready.countDown() }
            }
            if (!ready.await(500, TimeUnit.MILLISECONDS)) Log.i(TAG, "WINDOW_UNAVAILABLE case=$label")
        }.onFailure { Log.i(TAG, "WINDOW_ERROR case=$label type=${it.javaClass.simpleName}") }
        runCatching { topology() }.onSuccess { detail ->
            Log.i(TAG, "SEMANTICS case=$label $detail")
        }.onFailure { Log.i(TAG, "SEMANTICS_UNAVAILABLE case=$label type=${it.javaClass.simpleName}") }
    }
}
