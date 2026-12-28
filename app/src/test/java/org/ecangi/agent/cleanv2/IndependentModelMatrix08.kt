package org.ecangi.agent.cleanv2
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.junit.Test
import org.junit.Assert.assertTrue
class IndependentModelMatrix08 {
 @Test fun exhaustiveMetadataCrossProductOrdinaryScreenSaveCannotReverseAnOwnerDecision(){
  val failures=mutableListOf<String>();var checked=0
  for(pinned in listOf(false,true))for(archived in listOf(false,true))for(trashed in listOf(false,true))for(project in listOf("","private-synthetic")){
   val old=ChatSession("id","Owner renamed",listOf(ChatMessage("user","old",1)),1,pinned=pinned,archived=archived,trashed=trashed,trashRevision=2,project=project)
   val screen=ChatSession("id","Stale title",old.messages+ChatMessage("assistant","new message",2),2,pinned=!pinned,archived=!archived,trashed=!trashed,trashRevision=1,project=if(project.isEmpty())"stale" else "")
   val merged=ChatHistoryManager.merge(listOf(screen),listOf(old)).single();checked++
   if(merged.title!=old.title||merged.project!=old.project||merged.pinned!=old.pinned||merged.archived!=old.archived||merged.trashed!=old.trashed||merged.trashRevision!=old.trashRevision||merged.messages!=screen.messages)
     failures+="pinned=$pinned archived=$archived trash=$trashed project=$project"
  }
  println("metadata combinations=$checked failures=${failures.size}")
  assertTrue(failures.toString(),failures.isEmpty())
 }
}
