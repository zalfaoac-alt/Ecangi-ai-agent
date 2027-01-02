package org.ecangi.agent.iaaa.deepmemory
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.junit.Test
import org.junit.Assert.assertEquals
class IndependentRepresentation14 {
 @Test fun caseDistinctProjectRepresentationsMustNotExposeOtherProjectsFacts(){
  val sessions=listOf(ChatSession("A","first",listOf(ChatMessage("user","a")),1,project="Villa"),ChatSession(
      "B","second",listOf(ChatMessage("user","b")),1,project="villa"))
  val facts=sessions.map{FactStore.Fact(it.id,"private fixture ${it.id}",FactStore.Kind.FACT,1,1,project=it.project)}
  for(project in listOf("Villa","villa")){
   val chatIds=ChatProject.reminded(sessions,project).map{it.id}.toSet()
   val factIds=ChatProject.knownIn(facts,project).map{it.id}.toSet()
   println("project=$project chat scope=$chatIds fact scope=$factIds")
   assertEquals("Different representations of the same visible scope must agree",chatIds,factIds)
  }
 }
}
