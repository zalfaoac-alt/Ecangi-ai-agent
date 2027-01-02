package org.ecangi.agent.iaaa.deepmemory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.*
import java.io.File
import java.nio.file.Files
class IndependentFactRound17 {
 private fun store()=FactStore(File(Files.createTempDirectory("r17").toFile(),"facts.json"))
 private enum class FixtureState(val status: String, val trashed: Boolean) {
     CONFIRMED("CONFIRMED", false), PROVISIONAL("PROVISIONAL", false), TRASHED("CONFIRMED", true)
 }
 private fun data(id:String,txt:String,project:String,updated:Long, state: FixtureState = FixtureState.CONFIRMED)=
  JSONObject().put("id",id).put("text",txt).put("kind","FACT").put("status",state.status).put("project",project).put(
      "created",1).put("updated",updated).put("trashed",state.trashed)
 private fun put(s:FactStore,vararg row:JSONObject){s.mergeFrom(
     JSONArray().also{a->row.forEach{a.put(JSONObject(it.toString()))}})}
 @Test fun deletionOfOneProjectMustNotSuppressAnotherProjectFactAcrossSeeds(){
  var fails=0
  for(seed in 1..32){
   val s=store();val txt="synthetic budget value ${seed+3000}"
   val deleted=data("a$seed",txt,"Alpha",10,state=FixtureState.TRASHED)
   val live=data("b$seed",txt,"Beta",20)
   put(s,deleted);put(s,live)
   if(s.all().none{it.project=="Beta"&&it.text==txt})fails++
  }
  println("seeded cross-project suppression $fails/32")
  assertEquals(0,fails)
 }
 @Test fun orderOfThreeReplicasMustNotChangeCurrentOwnerState(){
  val orders=listOf(listOf(0,1,2),listOf(0,2,1),listOf(1,0,2),listOf(1,2,0),listOf(2,0,1),listOf(2,1,0))
  val observed=mutableSetOf<String>()
  for(order in orders){
   val s=store()
   val rows=listOf(data("shared","synthetic owner Alpha","P",10),data(
       "shared","synthetic model Beta","P",20, FixtureState.PROVISIONAL),data("shared","synthetic owner Gamma","P",30))
   for(i in order)put(s,rows[i])
   val f=s.get("shared")!!;observed+=f.text+"|"+f.status
   assertEquals("synthetic owner Gamma",f.text)
  }
  println("six permutations final owner state=$observed")
  assertEquals(1,observed.size)
 }
 @Test fun sameIdNewerOwnerCorrectionMustNotLoseConfirmedHistoryByImportOrder(){
  val rows=listOf(data("shared","synthetic owner Alpha","P",10),data(
      "shared","synthetic model Beta","P",20, FixtureState.PROVISIONAL),data("shared","synthetic owner Gamma","P",30))
  val orders=listOf(listOf(0,1,2),listOf(0,2,1),listOf(1,0,2),listOf(1,2,0),listOf(2,0,1),listOf(2,1,0))
  val histories=orders.map{order->val s=store();for(i in order)put(s,rows[i]);s.get("shared")!!.history.map{it.text}
      .toSet()}
  println("history permutations=$histories")
  assertTrue(histories.all{it.contains("synthetic owner Alpha")})
  assertEquals(1,histories.toSet().size)
 }
 @Test fun controlSeparateProjectsSameWordsWithoutDeletion(){
  val s=store();put(s,data("a","synthetic shared wording","Alpha",10),data("b","synthetic shared wording","Beta",20))
  assertEquals(setOf("Alpha","Beta"),s.all().map{it.project}.toSet())
 }

 @Test fun modelGuessRemainsSeparateAndSupersededAcrossAllSixImportOrders(){
  val rows=listOf(data("shared","synthetic owner Alpha","P",10),data(
      "shared","synthetic model Beta","P",20, FixtureState.PROVISIONAL),data("shared","synthetic owner Gamma","P",30))
  val orders=listOf(listOf(0,1,2),listOf(0,2,1),listOf(1,0,2),listOf(1,2,0),listOf(2,0,1),listOf(2,1,0))
  for(order in orders){
    val s=store()
    for(i in order) put(s,rows[i])
    val owner=s.get("shared")!!
    assertEquals(listOf("synthetic owner Alpha"),owner.history.map{it.text})
    val alternative=s.all().single{it.contradicts=="shared"}
    assertEquals("synthetic model Beta",alternative.text)
    assertEquals(FactStore.Status.SUPERSEDED,alternative.status)
    assertEquals("P",alternative.project)
  }
 }
}
