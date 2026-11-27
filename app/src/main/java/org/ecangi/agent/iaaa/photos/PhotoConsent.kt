package org.ecangi.agent.iaaa.photos

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.os.Bundle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Shows Android's own "allow Eagle to move / trash these photos?" dialog and waits for the owner's answer.
 * A see-through screen hosts the dialog and closes itself; no answer within 5 minutes counts as "no".
 */
class PhotoConsent : Activity() {
    companion object {
        private const val EXTRA_SENDER = "sender"; private const val EXTRA_ID = "id"
        private val waiting = ConcurrentHashMap<Int, CompletableDeferred<Boolean>>()
        private val next = AtomicInteger()

        /** Pure helper (tested): only Android's OK is a yes. */
        fun approved(resultCode: Int) = resultCode == RESULT_OK

        @Volatile private var shown: java.lang.ref.WeakReference<PhotoConsent>? = null

        /**
         * Android shows the dialog only while Eagle is on screen (or its accessibility service is on): otherwise the
         * owner is told to open Eagle, instead of waiting for a dialog that never appears.
         */
        fun canShow(): Boolean {
            val me = android.app.ActivityManager.RunningAppProcessInfo().also { android.app.ActivityManager.getMyMemoryState(it) }
            return me.importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE ||
                org.ecangi.agent.iaaa.screen.EagleAccessibilityService.instance != null
        }

        suspend fun ask(context: Context, sender: IntentSender): Boolean {
            check(canShow()) { "Open Eagle on the screen so Android can ask you to confirm; nothing changed." }
            val id = next.incrementAndGet(); val answer = CompletableDeferred<Boolean>()
            waiting[id] = answer
            return try {
                context.startActivity(Intent(context, PhotoConsent::class.java).putExtra(EXTRA_SENDER, sender).putExtra(EXTRA_ID, id)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
                withTimeoutOrNull(5 * 60_000L) { answer.await() } ?: false.also { shown?.get()?.finish() }   // no late "yes" after a "no"
            } finally { waiting.remove(id) }
        }
    }

    private var id = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        id = intent.getIntExtra(EXTRA_ID, 0); shown = java.lang.ref.WeakReference(this)
        @Suppress("DEPRECATION") val sender = intent.getParcelableExtra<IntentSender>(EXTRA_SENDER)
        if (sender == null || savedInstanceState != null) { if (savedInstanceState == null) done(false); return }
        runCatching { startIntentSenderForResult(sender, 1, null, 0, 0, 0) }.onFailure { done(false) }
    }

    @Deprecated("Activity result API is not used for IntentSender here")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        done(approved(resultCode))
    }

    private fun done(ok: Boolean) { waiting.remove(id)?.complete(ok); finish() }
}
