package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ConversationIdentityTest {
    private fun chat(id: String, project: String) = ChatSession(id, id,
        (0..19).map { ChatMessage(if (it%2==0) "user" else "assistant", "synthetic shared $it", it.toLong()) }, 20,
            project = project)

    @Test fun identicalClockAndTextRequireTheSelectedUniqueSessionAndProject() {
        val a=chat("A", "private"); val b=chat("B", "other")
        assertNull(ConversationIdentity.match(listOf(a,b), b.messages.takeLast(10), 10))
        assertEquals(b.id, ConversationIdentity.match(listOf(b), b.messages.takeLast(10), 10)!!.session.id)
        assertNotEquals(ConversationIdentity.sessionKey(a),ConversationIdentity.sessionKey(b))
        assertNotEquals(ConversationIdentity.sessionKey(a),ConversationIdentity.sessionKey(a.copy(project="other")))
    }

    @Test fun staleOrUnboundSummaryCannotBeReadByAnotherProjectOrAfterEdit() {
        val a=chat("A", "private"); val b=chat("B", "other")
        val store=SessionSummaries(File(Files.createTempDirectory("summary-verify").toFile(),"summary.json"))
        val key=ConversationIdentity.sessionKey(a)
        store.put(key, 5, "synthetic private summary", ConversationIdentity.fingerprint(a.messages,5))
        store.put(a.messages.first().timestamp.toString(),5,"ambiguous legacy")
        assertEquals("synthetic private summary",store.getVerified(key,a.messages)?.text)
        assertNull(store.getVerified(ConversationIdentity.sessionKey(b),b.messages))
        val edited=a.copy(messages=a.messages.mapIndexed{n,m-> if(n==2)m.copy(content="synthetic changed") else m})
        assertNull(store.getVerified(key,edited.messages))
        assertTrue(MemorySearch.summaryItems(store.toJson(),listOf(b,edited)).isEmpty())
        assertEquals(listOf("synthetic private summary"),MemorySearch.summaryItems(store.toJson(),listOf(a))
            .map{it.text})
        assertTrue(MemorySearch.summaryItems(store.toJson(),listOf(a.copy(trashed=true))).isEmpty())
        assertTrue(MemorySearch.summaryItems(store.toJson(),listOf(a.copy(project="moved"))).isEmpty())
    }

    @Test fun verifiedPrefixSurvivesAppendingMessagesButNotEditingCoveredContent() {
        val a=chat("A","P")
        val store=SessionSummaries(File(Files.createTempDirectory("summary-roll").toFile(),"summary.json"))
        val key=ConversationIdentity.sessionKey(a)
        val prefix=ConversationIdentity.fingerprint(a.messages,5)
        store.put(key,5,"synthetic retained",prefix)
        val more=a.messages+ChatMessage("user","synthetic later",50)
        assertEquals("synthetic retained",store.getVerified(key,more)?.text)
        val copied=SessionSummaries(File(Files.createTempDirectory("summary-copy").toFile(),"summary.json"))
        copied.mergeFrom(store.toJson())
        assertEquals("synthetic retained",copied.getVerified(key,more)?.text)
    }
}
