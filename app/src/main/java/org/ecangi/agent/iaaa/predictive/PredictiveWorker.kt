package org.ecangi.agent.iaaa.predictive

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.ecangi.agent.cleanv2.AppLanguage
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.iaaa.QuietHours
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import java.util.concurrent.TimeUnit

/** A periodic local-only read. WorkManager cancellation alone is not treated as authorization. */
class PredictiveWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val token = inputData.getString(TOKEN)
        val auditId = inputData.getString(SelfCheckBoundary.AUDIT_ID)
        if (token == null || !admitted(token, auditId)) return Result.failure()
        val registry = ModuleRegistry.forApp(applicationContext)
        val runtime = PredictiveRuntime.get(applicationContext)
        return attempt(runAttemptCount) {
            val result = runtime.scan(registry, token, true)
            currentCoroutineContext().ensureActive()
            if (result != null) runtime.notify(registry, result)
        }
    }

    companion object {
        internal const val WORK = "eagle-predictive-local"
        private const val TOKEN = "predictive_consent_token"
        private const val DAILY_HOURS = 24L
        internal fun validToken(token: String?): Boolean = token != null &&
            runCatching { java.util.UUID.fromString(token).toString() == token }.getOrDefault(false)

        /** Only a real consent token, and never a self-check run, may read the owner's evidence in the background. */
        internal suspend fun admitted(token: String, auditId: String?): Boolean =
            validToken(token) && !SelfCheckBoundary.effectsBlocked(currentCoroutineContext(), auditId)

        /** Changed evidence is retried within a bound; cancellation propagates; any other failure ends the run. */
        internal suspend fun attempt(number: Int, review: suspend () -> Unit): ListenableWorker.Result = try {
            review()
            ListenableWorker.Result.success()
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: PredictiveEvidenceChanged) {
            if (PredictiveScanPolicy.retryWorkerAfterChange(number)) ListenableWorker.Result.retry()
            else ListenableWorker.Result.failure()
        } catch (_: Exception) { ListenableWorker.Result.failure() }

        internal fun schedule(context: Context, token: String, replace: Boolean) {
            require(validToken(token))
            val request = PeriodicWorkRequestBuilder<PredictiveWorker>(DAILY_HOURS, TimeUnit.HOURS)
                .setInputData(workDataOf(TOKEN to token)).addTag("ignacio-module:predictive").build()
            val policy = if (replace) ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE
                else ExistingPeriodicWorkPolicy.KEEP
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, policy, request)
        }
        internal fun cancel(context: Context) { WorkManager.getInstance(context).cancelUniqueWork(WORK) }
    }
}

/** No account, quoted mail, title, identity, recommendation or model content in a lock-screen alert. */
internal object PredictiveNotification {
    private const val CHANNEL = "eagle-predictive"
    private const val ID = 9062

    fun copy(language: String): Pair<String, String> = when (language) {
        "ar" -> "الذكاء الاستباقي" to "هناك نقاط جديدة تستحق المراجعة داخل إيجل."
        "fr" -> "Intelligence prédictive" to "De nouveaux points méritent votre attention dans Eagle."
        else -> "Predictive Intelligence" to "There are new items to review in Eagle."
    }

    fun allowed(context: Context): Boolean = try {
        val manager = checkNotNull(context.getSystemService(NotificationManager::class.java))
        val title = copy(AppLanguage.current(context)).first
        manager.createNotificationChannel(NotificationChannel(CHANNEL, title, NotificationManager.IMPORTANCE_DEFAULT))
        val granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        permitted(granted, manager.areNotificationsEnabled(), manager.getNotificationChannel(CHANNEL)?.importance)
    } catch (_: Exception) { false }

    /** The phone's grant, its global switch and this channel's own switch must all allow the alert. */
    fun permitted(granted: Boolean, enabled: Boolean, importance: Int?): Boolean =
        granted && enabled && importance != NotificationManager.IMPORTANCE_NONE

    const val REVIEW_ACTION = "org.ecangi.agent.action.PREDICTIVE_REVIEW"
    internal fun reviewIntent(context: Context): Intent = Intent(context, CleanChatActivity::class.java)
        .setAction(REVIEW_ACTION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    fun post(context: Context) {
        val manager = checkNotNull(context.getSystemService(NotificationManager::class.java))
        val (title, text) = copy(AppLanguage.current(context))
        val review = PendingIntent.getActivity(context, ID, reviewIntent(context), PendingIntent.FLAG_IMMUTABLE)
        val channel = QuietHours.channelFor(context, CHANNEL)
        manager.notify(ID, Notification.Builder(context, channel).setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(title).setContentText(text).setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_SECRET).setContentIntent(review).build())
    }

    fun cancel(context: Context) { context.getSystemService(NotificationManager::class.java)?.cancel(ID) }
}
