package android.content
import java.io.File
import android.content.pm.PackageManager
open class Context(val filesDir:File=java.nio.file.Files.createTempDirectory("ctx").toFile()) { val applicationContext get()=this; val noBackupFilesDir get()=filesDir; val packageName="org.ignacio.test"; val packageManager=PackageManager(); fun checkSelfPermission(s:String)=0; private val prefs=Prefs(); fun getSharedPreferences(s:String,m:Int)=prefs; companion object{const val MODE_PRIVATE=0} }
class Prefs { private var v=false; fun getBoolean(s:String,d:Boolean)=v; fun edit()=this; fun putBoolean(s:String,b:Boolean):Prefs{v=b;return this}; fun commit()=true }
