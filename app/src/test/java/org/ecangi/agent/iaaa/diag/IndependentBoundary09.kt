package org.ecangi.agent.iaaa.diag
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
class IndependentBoundary09 {
 @Test fun malformedPersistedEvidenceCannotBecomeAnAcceptedCurrentKey(){
  for(raw in listOf("""{"status":"AUTHORIZED","at":"1000","basis":"METADATA"}""",
      """{"status":"AUTHORIZED","at":1000.8,"basis":"METADATA"}""",
      """{"status":"AUTHORIZED","at":1000,"basis":"METADATA"} trailing""")){
    val evidence=ServiceCredentialCheck.Evidence.decode(raw)
    println("malformed credential evidence accepted=${evidence!=null}")
    assertNull("No coercion or trailing invalid JSON",evidence)
  }
 }
 @Test fun exactTypedEvidenceRoundTrips(){
  val e=ServiceCredentialCheck.Evidence(
      ServiceCredentialCheck.Status.AUTHORIZED,1000,ServiceCredentialCheck.Basis.METADATA)
  assertEquals(e,ServiceCredentialCheck.Evidence.decode(e.encode()))
 }
}
