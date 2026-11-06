package org.ecangi.agent

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.util.UUID

/** Local elapsed-time reminder. Inexact alarms can be delayed by Android power management. */
class NotificationTool(private val context: Context) : LocalAgentTool {
    override val name = "schedule_reminder"
    override val description = "Schedule a local notification after a specified number of minutes."
    override fun run(input: String): String {
        val args = JSONObject(input)
        require(args.keys().asSequence().toSet() == setOf("text", "delay_minutes")) { "Expected text and delay_minutes" }
        val text = args.getString("text").trim()
        val minutes = args.getInt("delay_minutes")
        require(text.length in 1..200 && minutes in 1..10080) { "Invalid reminder text or delay" }
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            throw IllegalStateException("Notification permission is required. Allow notifications in Android Settings and try again.")
        }
        val id = UUID.randomUUID().toString()
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            action = "org.ignacio.aiagent.REMINDER"
            putExtra("reminder_text", text)
            putExtra("reminder_id", id)
        }
        val pending = PendingIntent.getBroadcast(context, id.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val trigger = SystemClock.elapsedRealtime() + minutes * 60_000L
        alarm.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, trigger, pending)
        return JSONObject().put("scheduled", true).put("id", id).put("text", text)
            .put("delay_minutes", minutes).put("timing", "inexact; Android may delay delivery").toString()
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "ignacio_reminders_v1"
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(channelId, "Ignacio reminders", NotificationManager.IMPORTANCE_HIGH))
        }
        val text = intent.getStringExtra("reminder_text") ?: return
        val id = intent.getStringExtra("reminder_id") ?: return
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Ignacio — Reminder")
            .setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true).setPriority(NotificationCompat.PRIORITY_HIGH).build()
        manager.notify(id.hashCode(), notification)
    }
}
