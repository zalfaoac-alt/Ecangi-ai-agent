package org.ecangi.agent.iaaa.documents
import org.json.*
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
class IndependentBoundary07 {
 private fun args(level:Any, status:Any?=null)=JSONObject().put("format","docx").put("title","synthetic")
  .put("content",JSONObject().put("blocks",JSONArray().put(JSONObject().put("type","heading").put("text","title")
      .put("level",level))))
  .apply{if(status!=null)put("status",status)}
 @Test fun fractionalAndWrongTypeHeadingLevelCannotSelectAnInteger(){
  val malformed=listOf(1.9,"2",true,JSONObject.NULL)
  for(value in malformed){
   val result=runCatching{DocumentRequest.parse(args(value))}
   println("level input=$value accepted=${result.isSuccess}")
   assertTrue("Invalid level $value",result.isFailure)
  }
 }
 @Test fun unknownExplicitDraftStatusCannotSilentlyBecomeFinal(){
  for(value in listOf("drafft",false,3,JSONObject.NULL)){
   val r=runCatching{DocumentRequest.parse(args(2,value))}
   println("invalid status=$value accepted=${r.isSuccess} draft=${r.getOrNull()?.draft}")
   assertTrue("Explicit malformed draft/final state must be rejected",r.isFailure)
  }
 }
 @Test fun validDraftFinalAndDefaultRemainUsable(){
  assertTrue(DocumentRequest.parse(args(2,"draft")).draft)
  assertFalse(DocumentRequest.parse(args(2,"final")).draft)
  assertFalse(DocumentRequest.parse(args(2)).draft)
  assertEquals(2,(DocumentRequest.parse(args(2)).blocks.single() as DocumentBlock.Heading).level)
 }
}
