package org.ecangi.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.junit.Test

/** Deterministic integration-contract checks. Network/Room end-to-end remains uncovered. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class IntegrationTest {
    @Test fun roomPersistsMessageAcrossFileDatabaseReopen() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = "room-reopen-" + System.nanoTime() + ".db"
        val id = "chat-" + System.nanoTime()
        val db = Room.databaseBuilder(context, SovereignDatabase::class.java, file).allowMainThreadQueries().build()
        try {
            db.dao().insertConversation(ConversationEntity(id, "Test", 1L))
            db.dao().insertChatLine(ChatLineEntity(id, 1, "user", "hello"))
        } finally { db.close() }
        val reopened = Room.databaseBuilder(context, SovereignDatabase::class.java, file).allowMainThreadQueries().build()
        try {
            val messages = reopened.dao().chatLines(id).first()
            assertEquals(1, messages.size)
            assertEquals("user", messages.single().role)
            assertEquals("hello", messages.single().content)
        } finally { reopened.close(); context.deleteDatabase(file) }
    }
    @Test fun inMemoryRoomStoresAndReadsMessageBeforeClose() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SovereignDatabase::class.java).allowMainThreadQueries().build()
        try {
            db.dao().insertConversation(ConversationEntity("memory-chat", "Test", 1L))
            db.dao().insertChatLine(ChatLineEntity("memory-chat", 1, "user", "stored"))
            assertEquals("stored", db.dao().chatLines("memory-chat").first().single().content)
        } finally { db.close() }
    }

    @Test fun imagePayloadRoutesExclusivelyToGemini() {
        val turns = JSONArray().put(JSONObject().put("role", "user").put("content", "inspect [IGNACIO_IMAGE_JPEG_BASE64]AA=="))
        assertEquals(listOf("gemini"), ProviderRoutingPolicy.order(turns))
        assertFalse(ProviderRoutingPolicy.order(turns).contains("groq"))
    }
    @Test fun imageMarkerInEarlierTurnStillForcesGemini() {
        val turns = JSONArray()
            .put(JSONObject().put("role", "user").put("content", "[IGNACIO_IMAGE_JPEG_BASE64]AA=="))
            .put(JSONObject().put("role", "user").put("content", "Describe the image"))
        assertEquals(listOf("gemini"), ProviderRoutingPolicy.order(turns))
    }
    @Test fun textRoutingHasDeterministicFallbackCandidates() {
        val candidates = ProviderRoutingPolicy.order(JSONArray())
        assertEquals("groq", candidates.first())
        assertEquals("deepseek", candidates[1])
        assertEquals(5, candidates.distinct().size)
    }
    @Test fun mockedProviderJsonContractRejectsHttpErrorBody() {
        val mockedHttp500Body = """{"error":{"message":"service unavailable"}}"""
        assertFalse(ProviderRoutingPolicy.isAgentResponseValid(mockedHttp500Body))
        assertTrue(ProviderRoutingPolicy.isAgentResponseValid("""{"type":"final","answer":"رد تجريبي"}"""))
    }
}
