package org.ecangi.agent.iaaa.diag
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
class IndependentRepresentation12 {
 @Test fun credentialAuthorityMustNotDependOnWhichJsonRuntimeIsInstalled(){
  val bad=listOf("""{"is_available":false,"is_available":true,"balance_infos":[]}""","""{'is_available':true,'balance_infos':[]}""",
   """{"is_available":true,"balance_infos":[],}""","""{"is_available":true,"balance_infos":[]/*comment*/}""")
  val allowed=bad.filter{ServiceCredentialCheck.classify("deepseek",200,it)==ServiceCredentialCheck.Status.AUTHORIZED}
  println("credential runtime="+org.json.JSONObject::class.java.protectionDomain?.codeSource?.location?.path+" " +
      "malformed authorized=$allowed")
  assertTrue(allowed.toString(),allowed.isEmpty())
 }
 @Test fun validCredentialMetadataStillVerifies(){
  assertEquals(ServiceCredentialCheck.Status.AUTHORIZED,ServiceCredentialCheck.classify("deepseek",200,"""{"is_available":true,"balance_infos":[]}"""))
 }
}
