package org.ecangi.agent.cleanv2
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.junit.Test
import org.junit.Assert.assertTrue
class IndependentModelMatrix08 {
 @Test fun exhaustiveMetadataCrossProductOrdinaryScreenSaveCannotReverseAnOwnerDecision(){
  val failures=mutableListOf<String>();var checked=0
  val flags = listOf(false, true)
  val combinations = flags.flatMap { pinned -> flags.flatMap { archived -> flags.map {
      trashed -> Triple(pinned, archived, trashed) } } }
  for ((pinned, archived, trashed) in combinations) for(project in listOf("","private-synthetic")){
   val old=ChatSession("id","Owner renamed",listOf(
       ChatMessage("user","old",1)),1,pinned=pinned,archived=archived,trashed=trashed,trashRevision=2,project=project)
   val screen=ChatSession("id","Stale title",old.messages+ChatMessage(
       "assistant","new message",2),2,pinned=!pinned,archived=!archived,trashed=!trashed,trashRevision=1,project=if(
       project.isEmpty())"stale" else "")
   val merged=ChatHistoryManager.merge(listOf(screen),listOf(old)).single();checked++
   if (!ownerMetadataMatches(merged, old) || merged.messages != screen.messages)
     failures+="pinned=$pinned archived=$archived trash=$trashed project=$project"
  }
  assertTrue(checked == 16)
  println("metadata combinations=$checked failures=${failures.size}")
  assertTrue(failures.toString(),failures.isEmpty())
 }
 private fun ownerMetadataMatches(actual: ChatSession, expected: ChatSession): Boolean {
  val identity = actual.title == expected.title && actual.project == expected.project
  val flags = actual.pinned == expected.pinned && actual.archived == expected.archived
  return identity && flags && actual.trashed == expected.trashed && actual.trashRevision == expected.trashRevision
 }
}
