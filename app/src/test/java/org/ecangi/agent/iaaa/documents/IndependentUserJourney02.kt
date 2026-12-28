package org.ecangi.agent.iaaa.documents
import org.json.*
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
class IndependentUserJourney02 {
 private fun source()=DocumentSource("md","Synthetic",JSONObject("""{"blocks":[{"type":"paragraph","text":"original token"}]}"""))
 @Test fun missingReplacementCannotSilentlyDeleteTheText(){
   val src=source(); val r=runCatching{DocumentEdit.apply(src,DocumentChange.parse(JSONArray("""[{"op":"replace_text","find":"token"}]""")))}
   println("missing with accepted=${r.isSuccess}, result=${r.getOrNull()?.content}")
   assertTrue("Missing required replacement is not explicit deletion",r.isFailure)
 }
 @Test fun structuredReplacementCannotBeCoercedIntoUserDocument(){
   val r=runCatching{DocumentEdit.apply(source(),DocumentChange.parse(JSONArray("""[{"op":"replace_text","find":"token","with":{"unexpected":"json"}}]""")))}
   assertTrue("A typed replacement must be a string",r.isFailure)
 }
 @Test fun explicitEmptyReplacementIsStillPossible(){
   val r=DocumentEdit.apply(source(),DocumentChange.parse(JSONArray("""[{"op":"replace_text","find":"token","with":""}]""")))
   assertEquals("original ",r.content.getJSONArray("blocks").getJSONObject(0).getString("text"))
 }
}
