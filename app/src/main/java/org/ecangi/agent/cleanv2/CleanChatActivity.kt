package org.ecangi.agent.cleanv2

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import org.ecangi.agent.cleanv2.components.EagleVisualTheme
import org.ecangi.agent.cleanv2.components.noticePlaces
import org.ecangi.agent.cleanv2.components.openedFrom
import org.ecangi.agent.iaaa.cognitive.Proactive
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.diag.Diagnostics
import org.ecangi.agent.iaaa.diag.DiagnosticsWorker
import org.ecangi.agent.iaaa.perf.PaceWatch
import org.ecangi.agent.iaaa.predictive.PredictiveReviewRequest
import org.ecangi.agent.iaaa.predictive.predictiveNotificationDestination
import org.ecangi.agent.iaaa.schedule.ScheduledWorker

/** The one window of Eagle: its lock, what other apps hand it, and the chat inside. */
class CleanChatActivity : ComponentActivity() {
    private val predictiveReview = PredictiveReviewRequest()
    private val unlock = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == RESULT_OK) {
            AppLock.awaySince = System.currentTimeMillis() + AppLock.GRACE_MS
            window.decorView.alpha = 1f; predictiveReview.lockChanged(locked = false)
        } else { AppLock.awaySince = null; finish() }
    }
    override fun onStart() {  // Optional lock (Settings): the phone's fingerprint / PIN on opening or after a minute away.
        super.onStart()
        PaceWatch.shown(this)
        val on = AppLock.enabled(this)
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val locked = AppLock.shouldLock(on, AppLock.phoneSecure(this), AppLock.awaySince, System.currentTimeMillis())
        predictiveReview.lockChanged(locked)
        if (AppLock.awaySince != AppLock.PROMPTING && locked)
            AppLock.intent(this)?.let {
                AppLock.awaySince = AppLock.PROMPTING
                window.decorView.alpha = 0f
                unlock.launch(it)
            }
    }
    override fun onStop() {
        predictiveReview.lockChanged(locked = true); super.onStop()
        PaceWatch.hidden(this)
        if (!isChangingConfigurations && AppLock.awaySince != AppLock.PROMPTING)
            AppLock.awaySince = System.currentTimeMillis()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) PaceWatch.created()
        DeviceKey.init(this)  // storage fails closed from here on
        Diagnostics.install(this)   // Phase 5A
        Thread {   // none of it is needed to draw the chat
            DiagnosticsWorker.schedule(applicationContext)
            Proactive.schedule(applicationContext)   // the morning note
            ScheduledWorker.planAll(applicationContext)   // reminders re-planned on every open
        }.start()
        if (savedInstanceState == null) { IncomingShare.accept(intent); openedFrom(this, intent) }
        predictiveReview.launched(savedInstanceState?.getBoolean(PredictiveReviewRequest.STATE_KEY), intent.action)
        setContent { EagleVisualTheme {
            CleanChatScreen()
            if (predictiveReview.unlocked) noticePlaces()
            // Keep the notification review in the existing locked host; no separate unlocked activity.
            if (predictiveReview.open) predictiveNotificationDestination { predictiveReview.close() }
        } }
    }
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) PaceWatch.touched(SystemClock.uptimeMillis() - event.eventTime)
        return super.dispatchTouchEvent(event)
    }
    /** Turning the phone, night mode or another font size redraws the screen in place: a running answer goes on (UI-08, 14). */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        TextSize.apply(this)
    }
    override fun onNewIntent(intent: Intent) {
        // The review request is saved separately; keep the original launch intent identity.
        super.onNewIntent(intent); IncomingShare.accept(intent); openedFrom(this, intent)
        predictiveReview.arrived(intent.action)
    }
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState); outState.putBoolean(PredictiveReviewRequest.STATE_KEY, predictiveReview.requested)
    }
}
