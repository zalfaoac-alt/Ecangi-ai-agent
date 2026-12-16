package org.ecangi.agent.cleanv2.live

import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.ecangi.agent.BuildConfig
import org.ecangi.agent.iaaa.selfcheck.TurnTrace
import org.ecangi.agent.iaaa.selfcheck.TurnTraceStore

/** Reuses the local audit trace; only allowlisted engine, error and time go into its spans. */
internal class LiveVoiceAudit(directory: File?, private val elapsed: () -> Long) {
    private val store = directory?.let { TurnTraceStore(it) }
    private val trace = TurnTrace(BuildConfig.VERSION_NAME, BuildConfig.AUDIT_COMMIT, System.currentTimeMillis())
    private val started = elapsed()
    private var last = started
    private var pending: TurnTraceStore.Pending? = null

    suspend fun begin() {
        pending = try { withContext(Dispatchers.IO) { store?.begin(trace) } } catch (_: IOException) {
            android.util.Log.w("EagleAudit", "LIVE_TRACE_START_UNAVAILABLE")
            null
        }
    }

    fun attempt(engine: LiveEngine, error: LiveError?) {
        if (engine == LiveEngine.ANDROID_TTS) return
        val now = elapsed()
        trace.provider("gemini", engine.id, (now - last).coerceAtLeast(0), code(error), null)
        last = now
    }

    suspend fun finish(error: LiveError?) {
        try {
            withContext(NonCancellable + Dispatchers.IO) {
                store?.record(trace, null, null, null, code(error), (elapsed() - started).coerceAtLeast(0), pending)
            }
        } catch (_: IOException) { android.util.Log.w("EagleAudit", "LIVE_TRACE_FINISH_UNAVAILABLE") }
    }

    companion object {
        fun code(error: LiveError?): String? = when (error) {
            null -> null
            LiveError.AUTH -> "AUTH"
            LiveError.IDLE -> "TIMEOUT"
            LiveError.NETWORK -> "NETWORK"
            LiveError.QUOTA -> "RATE_LIMIT"
            LiveError.STOPPED -> "STOPPED"
            LiveError.MEDIA, LiveError.CONFIG, LiveError.MODEL -> "UNAVAILABLE"
            LiveError.OWNER_WORDS_UNAVAILABLE -> "UNAVAILABLE"
            LiveError.PROVIDER -> "PROVIDER"
        }
    }
}
