package android.app
import android.content.Context
import android.content.Intent
class AlarmManager{companion object{const val RTC_WAKEUP=0};fun canScheduleExactAlarms()=true;fun cancel(p:PendingIntent){};fun setExactAndAllowWhileIdle(t:Int,m:Long,p:PendingIntent){};fun setAndAllowWhileIdle(t:Int,m:Long,p:PendingIntent){} }
class PendingIntent{companion object{const val FLAG_IMMUTABLE=1;const val FLAG_UPDATE_CURRENT=2;fun getBroadcast(c:Context,i:Int,t:Intent,f:Int)=PendingIntent();fun getActivity(c:Context,i:Int,t:Intent,f:Int)=PendingIntent()}}
class NotificationChannel(id:String,n:String,val importance:Int)
class NotificationManager{companion object{const val IMPORTANCE_HIGH=4;const val IMPORTANCE_NONE=0};fun createNotificationChannel(c:NotificationChannel){};fun getNotificationChannel(s:String):NotificationChannel?=NotificationChannel(s,s,4);fun areNotificationsEnabled()=true;fun notify(i:Int,n:Notification){}}
class Notification{companion object{const val VISIBILITY_PRIVATE=0};class BigTextStyle{fun bigText(s:String)=this};class Builder(c:Context,ch:String){fun setSmallIcon(i:Int)=this;fun setContentTitle(s:String)=this;fun setContentText(s:String)=this;fun setStyle(x:BigTextStyle)=this;fun setAutoCancel(a:Boolean)=this;fun setVisibility(i:Int)=this;fun setPublicVersion(n:Notification)=this;fun setContentIntent(n:PendingIntent)=this;fun build()=Notification()}}
