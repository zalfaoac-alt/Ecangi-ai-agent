package android.content
import java.io.File
interface SharedPreferences {
 fun getString(k:String,d:String?):String?
 fun edit():Editor
 interface Editor{fun putString(k:String,v:String):Editor;fun remove(k:String):Editor;fun commit():Boolean}
}
class FakePrefs(val data:MutableMap<String,String> = mutableMapOf()):SharedPreferences {
 override fun getString(k:String,d:String?)=data[k]?:d
 override fun edit()=object:SharedPreferences.Editor {
   override fun putString(k:String,v:String)=apply{data[k]=v}
   override fun remove(k:String)=apply{data.remove(k)}
   override fun commit()=true
 }
}
class AppInfo(val dataDir:String)
class Context(val noBackupFilesDir:File) {
 val applicationContext get()=this
 val applicationInfo=AppInfo(noBackupFilesDir.absolutePath)

 val files=mutableMapOf<String,FakePrefs>()
 var deletes=0
 fun getSharedPreferences(n:String,m:Int)=files.getOrPut(n){FakePrefs()}
 fun deleteSharedPreferences(n:String):Boolean {deletes++;files.remove(n);return true}
 companion object{const val MODE_PRIVATE=0}
}
