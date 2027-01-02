package org.ecangi.agent.iaaa.execution
import org.ecangi.agent.iaaa.FileWriteProof
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
class IndependentProofRound07 {
 @Test fun contradictoryMemoryReceiptMayNotProveSave(){
   val cases=listOf("""{"status":"saved","id":"e1","error":"write failed","ok":false}""","""{"status":"saved","id":123}""")
   val observed=cases.map { StepVerifier.verify("remember",true,it).status }
   println("contradictory / mistyped memory receipts=$observed")
   assertTrue("Failed or mistyped receipt cannot establish saved " +
       "memory",observed.none{it==StepVerifier.Status.VERIFIED})
 }
 @Test fun unsuccessfulWebReceiptCannotBeEvidenceOfResearch(){
   val cases=listOf("read_web_page" to """{"sourceId":"s1","httpCode":403,"error":"blocked","text":""}""",
     "web_search" to """{"results":[null],"error":"network failure"}""")
   val observed=cases.map{StepVerifier.verify(it.first,true,it.second).status}
   println("contradictory page and search receipts=$observed")
   assertTrue("Failed source retrieval cannot be verified",observed.none{it==StepVerifier.Status.VERIFIED})
 }
 @Test fun nonfiniteArithmeticCannotBeVerified(){
   val values=listOf("NaN","Infinity","-Infinity","1e9999")
   val observed=values.map{StepVerifier.verify("arithmetic",true,JSONObject().put("result",it).toString()).status}
   println("nonfinite results=$observed")
   assertTrue("Nonfinite numeric result not a calculation proof",observed.none{it==StepVerifier.Status.VERIFIED})
 }
 @Test fun fractionalByteReceiptCannotProveExactText(){
   val args=JSONObject().put("filename","a.txt").put("content","abc")
   val receipt=JSONObject().put("saved",true).put("filename","a.txt").put("readBack",true).put("bytes",3.9)
        .put("content_sha256",FileWriteProof.digest("abc".toByteArray()))
   val v=StepVerifier.verify("save_to_file",true,receipt.toString(),args)
   println("fractional bytes=3.9 actual content size=3 verdict=${v.status}")
   assertNotEquals("Byte-count readback must be integral and exact",StepVerifier.Status.VERIFIED,v.status)
 }
 @Test fun controlsValidAndInvalidReceiptsDistinguished(){
   assertEquals(StepVerifier.Status.VERIFIED,StepVerifier.verify("arithmetic",true,"""{"result":"12.5"}""").status)
   assertEquals(StepVerifier.Status.VERIFIED,StepVerifier.verify("remember",true,"""{"status":"saved","id":"e1"}""").status)
   assertFalse(StepVerifier.verify("read_web_page",true,"""{"error":"blocked"}""").ok)
   assertFalse(StepVerifier.verify("save_to_file",true,"""{"saved":true,"readBack":false,"bytes":3,"filename":"a.txt"}""").ok)
 }
}
