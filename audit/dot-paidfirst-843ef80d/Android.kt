package android.content
open class Context(private val p:SharedPreferences) {
 val applicationContext get()=this
 fun getSharedPreferences(n:String,m:Int)=p
 fun getString(id:Int,vararg values:Any?)="budget"
 fun <T> getSystemService(c:Class<T>):T=error("not exercised")
 companion object{const val MODE_PRIVATE=0}
}
interface SharedPreferences {
 fun getString(k:String,d:String?):String?
 fun getBoolean(k:String,d:Boolean):Boolean
 fun getLong(k:String,d:Long):Long
 fun edit():Editor
 interface Editor{
 fun remove(k:String):Editor;fun putString(k:String,v:String):Editor;fun putLong(k:String,v:Long):Editor;fun putBoolean(k:String,v:Boolean):Editor
 fun commit():Boolean;fun apply()
 }
}
