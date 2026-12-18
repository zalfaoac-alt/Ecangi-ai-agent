package org.ecangi.agent.iaaa.photos

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.os.Bundle
import androidx.core.content.IntentCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import java.lang.ref.WeakReference

/** One live system consent request at a time, bound to its own Activity on the main thread. */
class PhotoConsent : Activity() {
    companion object {
        private const val EXTRA_SENDER = "sender"
        private const val EXTRA_ID = "id"
        private const val REQUEST_CODE = 1
        private class Request(val id: String) {
            val answer = CompletableDeferred<Boolean>()
            var host: WeakReference<PhotoConsent>? = null
        }

        // All reads and writes of these fields are on the main thread.
        private var waiting: Request? = null

        fun approved(resultCode: Int) = resultCode == RESULT_OK

        internal fun canDispatch(requestId: String?, incomingId: String?, stopped: Boolean,
                                 recreated: Boolean, hasSender: Boolean): Boolean =
            requestId != null && requestId == incomingId && !stopped && !recreated && hasSender

        fun canShow(): Boolean {
            val me = android.app.ActivityManager.RunningAppProcessInfo().also { android.app.ActivityManager.getMyMemoryState(it) }
            return me.importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE ||
                org.ecangi.agent.iaaa.screen.EagleAccessibilityService.instance != null
        }

        suspend fun ask(context: Context, sender: IntentSender): Boolean = withContext(Dispatchers.Main.immediate) {
            currentCoroutineContext().ensureActive()
            if (ScreenPolicy.stopped.get() || waiting != null) return@withContext false
            check(canShow()) { "Open Eagle on the screen so Android can ask you to confirm; nothing changed." }
            val request = Request(java.util.UUID.randomUUID().toString())
            waiting = request
            val stopListener: (Boolean) -> Unit = { stopped -> if (stopped) request.answer.complete(false) }
            ScreenPolicy.addStopListener(stopListener)
            try {
                if (ScreenPolicy.stopped.get() || request.answer.isCompleted) return@withContext false
                context.startActivity(Intent(context, PhotoConsent::class.java).putExtra(EXTRA_SENDER, sender)
                    .putExtra(EXTRA_ID, request.id)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
                val ok = withTimeoutOrNull(5 * 60_000L) { request.answer.await() } ?: false
                ok && !ScreenPolicy.stopped.get()
            } finally {
                // Cancellation/timeout invalidates the exact request before closing its exact host.
                // Android may already have applied a system effect; never claim that closing undoes it.
                withContext(NonCancellable + Dispatchers.Main.immediate) {
                    ScreenPolicy.removeStopListener(stopListener)
                    if (waiting === request) waiting = null
                    request.host?.get()?.closeDialog()
                }
            }
        }
    }

    private var id: String? = null
    private var launched = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        id = intent.getStringExtra(EXTRA_ID)
        val request = waiting
        val sender = IntentCompat.getParcelableExtra(intent, EXTRA_SENDER, IntentSender::class.java)
        if (!canDispatch(request?.id, id, ScreenPolicy.stopped.get(), savedInstanceState != null, sender != null) ||
            request == null || request.answer.isCompleted || request.host?.get() != null) {
            if (savedInstanceState != null) {
                if (request != null && request.id == id) request.answer.complete(false)
                // The system child was launched by the previous instance; request its dismissal.
                finishActivity(REQUEST_CODE)
            }
            finish()
            return
        }
        val live = requireNotNull(request)
        live.host = WeakReference(this)
        try {
            startIntentSenderForResult(requireNotNull(sender), REQUEST_CODE, null, 0, 0, 0)
            launched = true
        } catch (_: Exception) {
            live.answer.complete(false)
            finish()
        }
    }

    @Deprecated("Activity result API is not used for IntentSender here")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_CODE) return
        launched = false
        waiting?.takeIf { it.id == id && it.host?.get() === this }?.answer
            ?.complete(approved(resultCode) && !ScreenPolicy.stopped.get())
        finish()
    }

    private fun closeDialog() {
        if (launched) finishActivity(REQUEST_CODE)
        launched = false
        finish()
    }

    override fun onDestroy() {
        waiting?.takeIf { it.id == id && it.host?.get() === this }?.answer?.complete(false)
        super.onDestroy()
    }
}
