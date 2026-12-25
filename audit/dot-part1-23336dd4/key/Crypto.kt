package androidx.security.crypto
import android.content.Context
import java.security.GeneralSecurityException
class MasterKey {
 companion object{const val DEFAULT_MASTER_KEY_ALIAS="test"}
 enum class KeyScheme { AES256_GCM }
 class Builder(val c:Context,val alias:String="test") {fun setKeyScheme(s:KeyScheme)=this;fun build()=MasterKey()}
}
object EncryptedSharedPreferences {
 enum class PrefKeyEncryptionScheme{AES256_SIV}
 enum class PrefValueEncryptionScheme{AES256_GCM}
 var failNext=false
 fun create(c:Context,n:String,k:MasterKey,p:PrefKeyEncryptionScheme,v:PrefValueEncryptionScheme):android.content.SharedPreferences {
   if(failNext){failNext=false;throw GeneralSecurityException("synthetic transient keystore exception")}
   return c.getSharedPreferences(n,0)
 }
}
