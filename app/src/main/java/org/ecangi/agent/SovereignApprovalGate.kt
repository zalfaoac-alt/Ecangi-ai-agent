package org.ecangi.agent

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.UUID
import android.content.Context
import android.content.Intent
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.os.Build
import androidx.core.app.NotificationCompat

data class ApprovalRequest(val id: String, val tool: String, val destination: String, val content: String)
enum class RiskLevel { LOW_RISK, HIGH_RISK }
interface SovereignLocalTool : LocalAgentTool { val riskLevel: RiskLevel }

/** A pending approval exists only in memory. Process death always denies; never auto-resume an SMS. */
object SovereignApprovalGate {
    private data class PendingDecision(val request: ApprovalRequest, val waiter: CompletableDeferred<Boolean>)
    private val decisions = ConcurrentHashMap<String, PendingDecision>()
    private val stateLock = Any()
    private val pending = MutableStateFlow<ApprovalRequest?>(null)
    val requests = pending.asStateFlow()

    suspend fun await(tool: String, destination: String, content: String): Boolean {
        val request = ApprovalRequest(UUID.randomUUID().toString(), tool, destination, content)
        val entry = PendingDecision(request, CompletableDeferred())
        synchronized(stateLock) {
            decisions[request.id] = entry
            pending.value = request
        }
        return try {
            withTimeoutOrNull(60_000L) { entry.waiter.await() } ?: false
        } finally {
            synchronized(stateLock) {
                decisions.remove(request.id, entry)
                if (pending.value?.id == request.id) {
                    pending.value = decisions.values.firstOrNull()?.request
                }
            }
        }
    }

    /** Live Room observer; process death cannot automatically resume execution. */
    suspend fun awaitPersisted(planId: String, dao: SovereignDao, context: Context): Boolean {
        notifyApprovalRequested(context, planId)
        val status = withTimeoutOrNull(300_000L) {
            dao.approvalPlanFlow(planId).first { it == null || it.status != "WAITING_FOR_APPROVAL" }?.status
        }
        context.getSystemService(NotificationManager::class.java).cancel(planId.hashCode())
        if (status == "APPROVED") return true
        if (status == null) dao.transitionApproval(planId, "WAITING_FOR_APPROVAL", "EXPIRED")
        return false
    }

    private fun notifyApprovalRequested(context: Context, planId: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val channel = "ignacio_approvals"
        manager.createNotificationChannel(NotificationChannel(
            channel, "Sovereign approvals", NotificationManager.IMPORTANCE_HIGH))
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val launch = PendingIntent.getActivity(context, planId.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("Ignacio — approval required")
            .setContentText("Open Ignacio to review and explicitly approve or reject the requested action.")
            .setContentIntent(launch).setAutoCancel(false).setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH).build()
        // On Android 13+, the owner must grant POST_NOTIFICATIONS; the in-app dialog remains available.
        if (Build.VERSION.SDK_INT < 33 ||
            androidx.core.content.ContextCompat.checkSelfPermission(context,
                android.Manifest.permission.POST_NOTIFICATIONS) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED) {
            manager.notify(planId.hashCode(), notification)
        }
    }

    fun respond(id: String, approved: Boolean) {
        decisions[id]?.waiter?.complete(approved)
    }
    fun denyPending() { decisions.values.forEach { it.waiter.complete(false) } }
}
