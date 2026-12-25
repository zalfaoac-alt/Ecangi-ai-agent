package android.content
import java.io.File
import android.content.pm.PackageManager
open class Context(val filesDir:File=java.nio.file.Files.createTempDirectory("ctx").toFile()) { val applicationContext get()=this; val noBackupFilesDir get()=filesDir; val packageName="org.ignacio.test"; val packageManager=PackageManager(); fun checkSelfPermission(s:String)=0; private val prefs=Prefs(); fun getSharedPreferences(s:String,m:Int)=prefs; fun<T>getSystemService(t:Class<T>):T?=when(t){android.app.AlarmManager::class.java->t.cast(android.app.AlarmManager());android.app.NotificationManager::class.java->t.cast(android.app.NotificationManager());else->null}; companion object{const val MODE_PRIVATE=0} }
class Prefs { private var v=false; fun getBoolean(s:String,d:Boolean)=v; fun edit()=this; fun putBoolean(s:String,b:Boolean):Prefs{v=b;return this}; fun commit()=true }
class Intent(val context:Context?=null,val type:Class<*>?=null){var action:String?=null;private val m=mutableMapOf<String,String>(); fun putExtra(k:String,v:String)=apply{m[k]=v};fun hasExtra(k:String)=m.containsKey(k);fun getStringExtra(k:String)=m[k];companion object{const val ACTION_BOOT_COMPLETED="boot";const val ACTION_TIMEZONE_CHANGED="tz";const val ACTION_TIME_CHANGED="time"}}
abstract class BroadcastReceiver{abstract fun onReceive(context:Context,intent:Intent)}
