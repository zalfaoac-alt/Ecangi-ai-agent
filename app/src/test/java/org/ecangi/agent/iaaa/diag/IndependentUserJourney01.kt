package org.ecangi.agent.iaaa.diag
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.deepmemory.FakePhone
import org.ecangi.agent.iaaa.deepmemory.FakePreferences
import java.nio.file.Files
class IndependentUserJourney01 {
 @Test fun transportAcceptanceCannotProveTheCurrentKeyWasAuthenticated(){
  val app=FakePhone(Files.createTempDirectory("audit01").toFile());val prefs=FakePreferences()
  GroqKeyStore.testStorage={prefs}
  try {
   val store=GroqKeyStore(app,"exa");store.save("synthetic-audit-key")
   val body="""{"success":false,"error":{"code":"AUTH"}}"""
   val callback=ServiceWatch.observeCredential({GroqKeyStore(app,it)},Service(Service.Kind.EXA),
       okhttp3.Request.Builder().url("https://api.exa.ai/search").header("x-api-key","synthetic-audit-key").build())!!
   assertFalse(ServiceCredentialCheck.verifiedSearch("exa","/search",200,body))
   callback(ServiceCredentialCheck.fromHttp(200),ServiceCredentialCheck.Basis.REQUEST_HTTP)
   println("synthetic application error " +
       "exists=${org.json.JSONObject(body).opt("success")==false}, recorded=${store.validation()}")
   assertNotEquals("A bare HTTP success does not prove " +
       "authentication",ServiceCredentialCheck.Status.AUTHORIZED,store.validation()?.atTime(System.currentTimeMillis()))
  } finally {GroqKeyStore.testStorage=null}
 }
 @Test fun actualTypedMetadataRemainsAccepted(){
  assertTrue(ServiceCredentialCheck.verifiedSearch("exa","/search",200,"""{"results":[]}"""))
  assertEquals(ServiceCredentialCheck.Status.AUTHORIZED,ServiceCredentialCheck.classify("deepseek",200,"""{"is_available":true,"balance_infos":[{"currency":"USD","total_balance":"1"}]}"""))
 }
}
