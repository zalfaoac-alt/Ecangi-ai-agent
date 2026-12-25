package org.ecangi.agent
import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import org.junit.Assert.*
import org.junit.Test
class KeyStoreConsultTest {
 private fun fixture()=Context(java.nio.file.Files.createTempDirectory("synthetic-keystore").toFile()).apply {
   getSharedPreferences("ignacio_secure_keys_v1",0).apply {
      data["deepseek_key"]="dummy-deep";data["gemini_key"]="dummy-gem";data["gmail_direct_key"]="dummy-mail"
   }
 }
 @Test fun transientEncryptedPreferencesOpenMustPreserveAllCredentials(){
   val c=fixture()
   EncryptedSharedPreferences.failNext=true
   runCatching{GroqKeyStore(c,"deepseek").read()}
   val after=c.getSharedPreferences("ignacio_secure_keys_v1",0).data
   assertEquals("must never delete shared credential store on transient exception",0,c.deletes)
   assertEquals(setOf("deepseek_key","gemini_key","gmail_direct_key"),after.keys)
   assertEquals("dummy-deep",GroqKeyStore(c,"deepseek").read())
 }
 @Test fun transientOpenMustNotEraseOtherProvidersCredentials(){
   val c=fixture()
   EncryptedSharedPreferences.failNext=true
   runCatching{GroqKeyStore(c,"deepseek").read()}
   assertEquals("other providers are recoverable after the transient exception passes",
      setOf("deepseek_key","gemini_key","gmail_direct_key"),
      c.getSharedPreferences("ignacio_secure_keys_v1",0).data.keys)
 }
 @Test fun healthyOpenPreservesCredentials(){
   val c=fixture()
   EncryptedSharedPreferences.failNext=false
   assertEquals("dummy-deep",GroqKeyStore(c,"deepseek").read())
   assertEquals(0,c.deletes)
   assertEquals(3,c.getSharedPreferences("ignacio_secure_keys_v1",0).data.size)
 }
 @Test fun existingPreserveOnFailureFlagDoesNotDelete(){
   val c=fixture()
   EncryptedSharedPreferences.failNext=true
   assertTrue(runCatching{GroqKeyStore(c,"deepseek",preserveOnFailure=true).read()}.isFailure)
   assertEquals(0,c.deletes)
   assertEquals(3,c.getSharedPreferences("ignacio_secure_keys_v1",0).data.size)
 }
}
