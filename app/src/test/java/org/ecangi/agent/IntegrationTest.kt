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
    @Test fun approvalTransitionsAreAtomicAndDenialCannotBeReapproved() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SovereignDatabase::class.java).allowMainThreadQueries().build()
        try {
            val dao = db.dao()
            val id = "approval-" + System.nanoTime()
            dao.upsertApprovalPlan(ApprovalPlanEntity(id, """{"tool":"send_sms","destination":"test","content":"hello"}""",
                "WAITING_FOR_APPROVAL", System.currentTimeMillis()))
            assertEquals(0, dao.transitionApproval(id, "APPROVED", "REJECTED"))
            assertEquals(1, dao.transitionApproval(id, "WAITING_FOR_APPROVAL", "REJECTED"))
            assertEquals(0, dao.transitionApproval(id, "WAITING_FOR_APPROVAL", "APPROVED"))
            assertEquals("REJECTED", dao.approvalPlan(id)?.status)
        } finally { db.close() }
    }

    @Test fun approvalCannotBeExecutedWithoutExplicitTransition() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SovereignDatabase::class.java).allowMainThreadQueries().build()
        try {
            val dao = db.dao()
            val id = "pending-" + System.nanoTime()
            dao.upsertApprovalPlan(ApprovalPlanEntity(id, """{"tool":"make_call","destination":"test"}""",
                "WAITING_FOR_APPROVAL", System.currentTimeMillis()))
            assertTrue(dao.approvedPlans().none { it.taskId == id })
            assertEquals(1, dao.transitionApproval(id, "WAITING_FOR_APPROVAL", "APPROVED"))
            assertTrue(dao.approvedPlans().any { it.taskId == id })
            assertEquals(0, dao.transitionApproval(id, "WAITING_FOR_APPROVAL", "APPROVED"))
        } finally { db.close() }
    }

    @Test fun interruptedTaskRequiresReviewAndRecoveryIsIdempotent() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val engine = PersistentTaskEngine(context)
        val queued = engine.enqueue("Test interruption recovery " + System.nanoTime())
        assertEquals(TaskState.QUEUED, queued.state)
        assertEquals(TaskState.RUNNING, engine.start(queued.id).state)
        assertEquals(1, engine.recoverInterrupted(queued.id))
        assertEquals(0, engine.recoverInterrupted(queued.id))
        val restored = engine.list().first().single { it.id == queued.id }
        assertEquals(TaskState.FAILED, restored.state)
        assertEquals("INTERRUPTED_REQUIRES_EXPLICIT_REVIEW", restored.error)
        assertTrue(engine.events(queued.id).any { it.contains("INTERRUPTED") })
    }

    @Test fun disabledProvidersCannotExecuteNetworkTransport() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var invoked = 0
        val fake = object : ChatTransport {
            override fun ask(key: String, turns: JSONArray): String {
                invoked++
                return """{"type":"final","answer":"unexpected"}"""
            }
        }
        val router = SmartRouter(context,
            providers = listOf("groq" to fake),
            credentialProvider = { "test-credential" },
            providerEnabled = { false },
            enforceCredentialFormat = false)
        try {
            router.ask("", JSONArray().put(JSONObject().put("role", "user").put("content", "hello")))
            fail("Disabled provider must fail closed")
        } catch (expected: AllProvidersUnavailableException) {
            assertEquals(0, invoked)
        }
    }

    @Test fun routerRejectsInvalidCredentialsBeforeTransportCall() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var invoked = 0
        val fake = object : ChatTransport {
            override fun ask(key: String, turns: JSONArray): String {
                invoked++
                return """{"type":"final","answer":"unexpected"}"""
            }
        }
        val router = SmartRouter(context,
            providers = listOf("groq" to fake),
            credentialProvider = { "invalid" },
            providerEnabled = { true },
            enforceCredentialFormat = true)
        try {
            router.ask("", JSONArray().put(JSONObject().put("role", "user").put("content", "hello")))
            fail("Invalid API credential must fail preflight")
        } catch (expected: AllProvidersUnavailableException) {
            assertEquals(0, invoked)
        }
    }

    @Test fun routerNeverSendsVideoToTextOnlyProvider() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var invoked = 0
        val fake = object : ChatTransport {
            override fun ask(key: String, turns: JSONArray): String {
                invoked++
                return """{"type":"final","answer":"unexpected"}"""
            }
        }
        val router = SmartRouter(context,
            providers = listOf("groq" to fake),
            credentialProvider = { "test-credential" },
            providerEnabled = { true },
            enforceCredentialFormat = false)
        try {
            router.ask("", JSONArray().put(JSONObject().put("role", "user").put("content", "[IGNACIO_VIDEO_FRAME]AA==")))
            fail("Video must not be downgraded to a text provider")
        } catch (expected: VisionProviderUnavailableException) {
            assertEquals(0, invoked)
        }
    }

    @Test fun repositoryAppendsMessagesInOrderAndUpdatesConversationTitle() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SovereignDatabase::class.java).allowMainThreadQueries().build()
        try {
            val repo = RoomChatRepository(context, db)
            val conversation = repo.create()
            repo.append(conversation.id, ChatLine("user", "First request"))
            repo.append(conversation.id, ChatLine("assistant", "First answer"))
            repo.append(conversation.id, ChatLine("user", "Second request"))
            assertEquals(listOf("First request", "First answer", "Second request"),
                repo.read(conversation.id).first().map { it.content })
            assertEquals("First request", repo.list().first().single().title)
        } finally { db.close() }
    }

    @Test fun repositoryRejectsAppendToNonexistentConversation() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, SovereignDatabase::class.java).allowMainThreadQueries().build()
        try {
            val repo = RoomChatRepository(context, db)
            try {
                repo.append("missing-chat", ChatLine("user", "should-not-store"))
                fail("Appending to missing chat must fail")
            } catch (expected: IllegalStateException) {
                assertEquals(emptyList<ChatLine>(), repo.read("missing-chat").first())
            }
        } finally { db.close() }
    }

    @Test fun routerRejectsInvalidGroqResponseAndUsesDeepSeek() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val called = mutableListOf<String>()
        fun fake(name: String, answer: String) = object : ChatTransport {
            override fun ask(key: String, turns: JSONArray): String {
                called.add(name)
                return answer
            }
        }
        val router = SmartRouter(context,
            providers = listOf(
                "groq" to fake("groq", """{"error":"bad response"}"""),
                "deepseek" to fake("deepseek", """{"type":"final","answer":"recovered"}""")
            ),
            credentialProvider = { "test-credential" },
            providerEnabled = { true },
            enforceCredentialFormat = false
        )
        val answer = router.ask("", JSONArray().put(JSONObject().put("role", "user").put("content", "hello")))
        assertEquals(listOf("groq", "deepseek"), called)
        assertEquals("recovered", JSONObject(answer).getString("answer"))
    }

    @Test fun routerFailsClosedForImageWhenGeminiIsUnavailable() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var groqCalls = 0
        val groq = object : ChatTransport {
            override fun ask(key: String, turns: JSONArray): String {
                groqCalls++
                return """{"type":"final","answer":"should-not-run"}"""
            }
        }
        val router = SmartRouter(context,
            providers = listOf("groq" to groq),
            credentialProvider = { "test-credential" },
            providerEnabled = { true },
            enforceCredentialFormat = false
        )
        val turns = JSONArray().put(JSONObject().put("role", "user").put("content", "[IGNACIO_IMAGE_JPEG_BASE64]AA=="))
        try {
            router.ask("", turns)
            fail("Image request must not silently fall back to a text-only provider")
        } catch (expected: VisionProviderUnavailableException) {
            assertEquals(0, groqCalls)
        }
    }


    @Test fun http500FromGroqFallsBackToDeepSeek() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val called = mutableListOf<String>()
        val groq = object : ChatTransport {
            override fun ask(key: String, turns: JSONArray): String {
                called += "groq"
                throw ProviderHttpException(500, "groq", "simulated server error")
            }
        }
        val deepseek = object : ChatTransport {
            override fun ask(key: String, turns: JSONArray): String {
                called += "deepseek"
                return """{"type":"final","answer":"recovered"}"""
            }
        }
        val router = SmartRouter(context, listOf("groq" to groq, "deepseek" to deepseek),
            credentialProvider = { "test-credential" }, providerEnabled = { true },
            enforceCredentialFormat = false)
        val result = JSONObject(router.ask("", JSONArray().put(JSONObject().put("role", "user").put("content", "hello"))))
        assertEquals(listOf("groq", "deepseek"), called)
        assertEquals("recovered", result.getString("answer"))
        assertEquals("deepseek", router.lastUsedProvider)
    }

    @Test fun bothProvidersFailWithArabicUnavailableMessage() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val called = mutableListOf<String>()
        fun failing(name: String) = object : ChatTransport {
            override fun ask(key: String, turns: JSONArray): String {
                called += name
                throw java.io.IOException("simulated upstream failure")
            }
        }
        val router = SmartRouter(context,
            listOf("groq" to failing("groq"), "deepseek" to failing("deepseek")),
            credentialProvider = { "test-credential" }, providerEnabled = { true },
            enforceCredentialFormat = false)
        try {
            router.ask("", JSONArray().put(JSONObject().put("role", "user").put("content", "hello")))
            fail("Both providers failing must reject the request")
        } catch (expected: AllProvidersUnavailableException) {
            assertEquals(listOf("groq", "deepseek"), called)
            assertTrue(expected.message.orEmpty().contains("جميع مزودي"))
        }
    }

    @Test fun injectedRouterFallsBackFromGroqFailureToDeepSeek() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val called = mutableListOf<String>()
        val groq = object : ChatTransport {
            override fun ask(key: String, turns: JSONArray): String {
                called.add("groq")
                throw java.io.IOException("simulated upstream failure")
            }
        }
        val deepseek = object : ChatTransport {
            override fun ask(key: String, turns: JSONArray): String {
                called.add("deepseek")
                return """{"type":"final","answer":"deepseek-response"}"""
            }
        }
        val router = SmartRouter(context,
            providers = listOf("groq" to groq, "deepseek" to deepseek),
            credentialProvider = { "test-credential" },
            providerEnabled = { true },
            enforceCredentialFormat = false
        )
        val answer = router.ask("", JSONArray().put(JSONObject().put("role", "user").put("content", "hello")))
        assertEquals(listOf("groq", "deepseek"), called)
        assertEquals("deepseek", router.lastUsedProvider)
        assertEquals("deepseek-response", JSONObject(answer).getString("answer"))
    }

    @Test fun injectedRouterNeverSendsImageToTextProvider() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val called = mutableListOf<String>()
        fun fake(name: String) = object : ChatTransport {
            override fun ask(key: String, turns: JSONArray): String {
                called.add(name)
                return """{"type":"final","answer":"vision-response"}"""
            }
        }
        val router = SmartRouter(context,
            providers = listOf("groq" to fake("groq"), "gemini" to fake("gemini")),
            credentialProvider = { "test-credential" },
            providerEnabled = { true },
            enforceCredentialFormat = false
        )
        val turns = JSONArray().put(JSONObject().put("role", "user").put("content", "[IGNACIO_IMAGE_JPEG_BASE64]AA=="))
        assertEquals("vision-response", JSONObject(router.ask("", turns)).getString("answer"))
        assertEquals(listOf("gemini"), called)
        assertEquals("gemini", router.lastUsedProvider)
    }

    @Test fun roomRepositoryPersistsSubmittedChatAcrossDatabaseReopen() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = "room-reopen-" + System.nanoTime() + ".db"
        val db = Room.databaseBuilder(context, SovereignDatabase::class.java, file).allowMainThreadQueries().build()
        val chatId: String
        try {
            val repo = RoomChatRepository(context, db)
            chatId = repo.create().id
            repo.append(chatId, ChatLine("user", "hello"))
            assertEquals("hello", repo.read(chatId).first().single().content)
        } finally { db.close() }
        val reopened = Room.databaseBuilder(context, SovereignDatabase::class.java, file).allowMainThreadQueries().build()
        try {
            val repo = RoomChatRepository(context, reopened)
            val messages = repo.read(chatId).first()
            assertEquals(1, messages.size)
            assertEquals("user", messages.single().role)
            assertEquals("hello", messages.single().content)
        } finally { reopened.close(); context.deleteDatabase(file) }
    }
    @Test fun queuedTaskSurvivesFileDatabaseReopen() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val filename = "queued-reopen-" + System.nanoTime() + ".db"
        val taskId = "queued-" + System.nanoTime()
        val now = java.time.Instant.now().toString()
        val first = Room.databaseBuilder(context, SovereignDatabase::class.java, filename)
            .allowMainThreadQueries().build()
        try {
            first.dao().insertTask(TaskStateEntity(taskId, "resume later", "QUEUED", now, now, null))
            assertEquals("QUEUED", first.dao().task(taskId)?.state)
        } finally { first.close() }
        val reopened = Room.databaseBuilder(context, SovereignDatabase::class.java, filename)
            .allowMainThreadQueries().build()
        try {
            assertEquals("QUEUED", reopened.dao().task(taskId)?.state)
        } finally { reopened.close(); context.deleteDatabase(filename) }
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
