package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Differential invariants under ordering, identity, content and scope transformations. Synthetic messages only. */
class ContextDifferentialWitnessTest {
    @get:Rule val tmp=TemporaryFolder()
    private fun chat(id:String,project:String,tag:String="fixture")=ChatSession(id,id,
        (0..11).map { i->ChatMessage(if(i%2==0)"user" else "assistant","$tag quasar message $i",100L+i) },
        200,project=project)
    private fun store(name:String="summary.json")=SessionSummaries(File(tmp.root,name))
    private fun add(s:ChatSession,text:String,covered:Int=5) {
        store().put(ConversationIdentity.sessionKey(s),covered,text,ConversationIdentity.fingerprint(s.messages,
            covered))
    }
    private fun items(sessions:List<ChatSession>)=MemorySearch.summaryItems(store().toJson(),sessions).map{it.text}
    @Test fun orderPermutationDoesNotChooseWrongHistoryAtIdenticalClock() {
        val a=chat("a","p","alpha");val b=chat("b","q","beta");val c=chat("c","p","gamma")
        for (order in listOf(listOf(a,b,c),listOf(c,b,a),listOf(b,a,c))) {
            val result=ConversationIdentity.match(order,b.messages.takeLast(8),8)
            assertEquals("b",result?.session?.id);assertEquals(b.messages,result?.messages)
        }
    }
    @Test fun indistinguishableHistoryFailsClosedForEveryOrder() {
        val a=chat("a","p");val b=chat("b","q")
        for(order in listOf(listOf(a,b),listOf(b,a))) assertNull(ConversationIdentity.match(order,
            a.messages.takeLast(8),8))
    }
    @Test fun trashedDuplicateCannotObstructOneLiveIdentity() {
        val a=chat("a","p");val b=chat("b","q").copy(trashed=true)
        assertEquals("a",ConversationIdentity.match(listOf(a,b),a.messages.takeLast(8),8)?.session?.id)
    }
    @Test fun sameSessionAndPrefixCannotReuseSummaryAfterProjectMove() {
        val a=chat("a","p");add(a,"quasar retained")
        assertEquals(listOf("quasar retained"),items(listOf(a)))
        assertTrue(items(listOf(a.copy(project="P"))).isEmpty())
        assertTrue(items(listOf(a.copy(project="q"))).isEmpty())
    }
    @Test fun duplicateLiveSessionIdentityCannotCertifySummaryEvenIfBytesMatch() {
        val a=chat("a","p");add(a,"quasar retained")
        assertTrue(items(listOf(a,a.copy(title="other title"))).isEmpty())
        assertEquals(listOf("quasar retained"),items(listOf(a,a.copy(trashed=true))))
    }
    @Test fun localConnectorFlagChangeInvalidatesPreviouslyVerifiedPrefix() {
        val a=chat("a","p");add(a,"quasar retained")
        val changed=a.copy(messages=a.messages.mapIndexed{i,m->if(i==1)m.copy(localConnectorResult=true) else m})
        assertTrue(items(listOf(changed)).isEmpty())
        assertEquals(listOf("quasar retained"),items(listOf(a)))
    }
    @Test fun uncoveredAppendAndEditDoNotInvalidateCoveredPrefix() {
        val a=chat("a","p");add(a,"quasar retained")
        val more=a.copy(messages=a.messages.mapIndexed{i,m->if(i==10)m.copy(content="outside prefix edit") else m}+
            ChatMessage("user","later words",999))
        assertEquals(listOf("quasar retained"),items(listOf(more)))
        val touched=more.copy(messages=more.messages.mapIndexed{i,m->if(i==4)m.copy(content="covered edit") else m})
        assertTrue(items(listOf(touched)).isEmpty())
    }
    @Test fun copiedSummaryKeepsFingerprintAndRefusesForeignProject() {
        val a=chat("a","p");add(a,"quasar retained")
        val restored=store("restored.json");restored.mergeFrom(store().toJson())
        assertEquals(listOf("quasar retained"),MemorySearch.summaryItems(restored.toJson(),listOf(a)).map{it.text})
        assertTrue(MemorySearch.summaryItems(restored.toJson(),listOf(a.copy(project="other"))).isEmpty())
    }
    @Test fun connectorResponseNeverBecomesIndexedModelContext() {
        val a=ChatSession("a","a",listOf(ChatMessage("user","quasar fixture",100),
            ChatMessage("assistant","PRIVATE_SYNTHETIC_CONNECTOR_RESULT",101,
                localConnectorResult=true)),102,project="p")
        val row=ArchiveSearch.rowsOf(a,emptySet(),Long.MIN_VALUE,true).single().second
        assertTrue(row.contains("quasar fixture"));assertFalse(row.contains("PRIVATE_SYNTHETIC_CONNECTOR_RESULT"))
    }
    @Test fun duplicateClockOccurrencesCannotAdvanceIndexCursorAndHideOne() {
        val a=ChatSession("a","a",listOf(ChatMessage("user","quasar first",100),ChatMessage("assistant","reply",101),
            ChatMessage("user","quasar second",100),ChatMessage("assistant","second reply",102)),103,project="p")
        val index=FakeArchive()
        assertFalse(ArchiveSearch.sync(listOf(a),index));assertNull(index.marks()["a"])
        assertEquals(2,ArchiveSearch.rowsOf(a,emptySet(),Long.MIN_VALUE,false).size)
    }
}
