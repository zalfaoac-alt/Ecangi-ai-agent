package android.service.notification
import android.content.Context
import android.app.Notification
open class NotificationListenerService:Context(){open fun onListenerConnected(){};open fun onListenerDisconnected(){};open fun onNotificationPosted(sbn:StatusBarNotification?){} }
class StatusBarNotification(val packageName:String,val notification:Notification?, val postTime:Long,val key:String)
