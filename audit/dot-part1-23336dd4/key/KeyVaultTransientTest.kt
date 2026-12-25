package org.ecangi.agent
import android.content.SharedPreferences
import android.content.FakePrefs
import java.io.IOException
import java.security.GeneralSecurityException
import org.junit.Test
import org.junit.Assert.*
class KeyVaultTransientTest {
 private class Phone(private val failure:Exception):KeyVaultPhone {
   var existing:FakePrefs?=FakePrefs(mutableMapOf("deepseek_key" to "dummy-deep","gemini_key" to "dummy-gem","gmail_direct_key" to "dummy-mail"))
   var attempts=0
   var moves=0
   override fun open(name:String):SharedPreferences {
     attempts++
     if(attempts<=3) throw failure
     return existing?:FakePrefs().also{existing=it}
   }
   override fun holdsCredentials(name:String)=existing!=null
   override fun key()=PhoneKey.PRESENT
   override fun keyWorks()=true
   override fun setAside(name:String):Boolean{moves++;existing=null;return true}
   override fun pause(){}
 }
 private fun prove(failure:Exception){
   val phone=Phone(failure)
   val vault=SealedKeyVault(phone,"keys"){}
   val opened=vault.writing(mayReplace=true)
   // A fourth open would succeed with all three credentials. A key still working does not prove
   // a generic transient IOException or GeneralSecurityException from opening the file is permanent.
   assertEquals("A recoverable file must not be displaced by a new credential entry",0,phone.moves)
   assertEquals("dummy-gem",vault.reading()?.getString("gemini_key",""))
 }
 @Test fun temporaryIoFailureIsNotProofTheFileIsPermanentlyUnreadable()=prove(IOException("synthetic temporary file access error"))
 @Test fun temporarySecurityFailureIsNotProofTheFileIsPermanentlyUnreadable()=prove(GeneralSecurityException("synthetic temporary open failure"))
}
