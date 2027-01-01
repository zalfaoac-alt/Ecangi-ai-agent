package org.ecangi.agent.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.ChatTurn
import org.ecangi.agent.cleanv2.TemporaryChat
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.BackgroundTaskController
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.DenyAllAuthorizations
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.governance.StrictLocal
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Fresh emulator only. The native chat decision must produce a durable WorkManager task, not a promise in prose. */
@RunWith(AndroidJUnit4::class)
class AutoDeepResearchHandoffDeviceTest : InstrumentationBase() {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val store get() = BackgroundTaskStore(app.filesDir)
    private val tag = "AUTO-RESEARCH-" + UUID.randomUUID().toString()
    private val question = "Conduct a deep public-web research study about jobs and salaries for the fictional $tag."
    private val memory = SovereignMemory(MemoryStore(File(app.cacheDir, "${tag}-notes.json")),
        MemoryStore(File(app.cacheDir, "${tag}-trash.json")))

    private suspend fun send(text: String, temporary: Boolean = false): AgentAnswer {
        val proposed = AtomicBoolean(false)
        val understood = AtomicBoolean(false)
        ModelProviderFactory.modelOverride = { object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                val offered = (0 until tools.length()).any { i ->
                    tools.optJSONObject(i)?.optJSONObject("function")?.optString("name") == "think_deeply"
                }
                // The mind writes his limit down in his own words; from then on the code keeps it, also against the mind.
                return if (offered && text.startsWith(LIMIT) && understood.compareAndSet(false, true)) ModelTurn(null, listOf(
                    NativeToolCall("limit-fixture", "understand_request", JSONObject().put("goal", "a study from his data")
                        .put("limits", JSONArray().put(JSONObject().put("kind", "no_web").put("his_words", LIMIT))).toString())))
                else if (offered && proposed.compareAndSet(false, true)) ModelTurn(null, listOf(
                    NativeToolCall("deep-fixture", "think_deeply",
                        """{"reason":"The owner's request needs in-depth public research","research":true}""")))
                else {
                    val prompt = messages.optJSONObject(messages.length() - 1)?.optString("content").orEmpty()
                    // No external search can be issued from this test's script, even if the old inline path runs.
                    if (prompt.contains("Write up to")) ModelTurn("""{"queries":[]}""")
                    else ModelTurn("""{"mode":"chat","answer":"Fixture result.","citations":[]}""")
                }
            }
        } }
        return if (!temporary) ChatTurn.run(app, memory, DenyAllAuthorizations(), text, emptyList())
            else withContext(TemporaryChat) { ChatTurn.run(app, memory, DenyAllAuthorizations(), text, emptyList()) }
    }

    private companion object { const val LIMIT = "Do not search the web" }

    private fun matching() = store.list().filter { task ->
        task.steps.any { it.instruction.contains(tag) }
    }

    @Test fun oneDeepResearchChatCreatesOnePersistedAndScheduledTask() = runBlocking {
        val prior = StrictLocal.on()
        try {
            StrictLocal.set(app, false)
            val answer = send(question)
            val task = matching().singleOrNull()
            assertTrue("A semantic deep-research request must create one durable task; answer=$answer", task != null)
            val id = requireNotNull(task).id
            assertEquals(id, matching().single().id)
            assertTrue("The receipt must come from native scheduling and identify the persisted task",
                answer.toolResults.any { it.success && it.output.contains(id) })
            val work = WorkManager.getInstance(app).getWorkInfosForUniqueWork("ignacio-bg:$id")
                .get(10, TimeUnit.SECONDS)
            assertTrue("The durable task must also have an actual WorkManager entry", work.isNotEmpty())
        } finally {
            matching().forEach { BackgroundTaskController(app).stop(it.id) }
            StrictLocal.set(app, prior)
        }
    }

    @Test fun temporaryAndSuppliedOnlyChatCannotPersistAResearchTask() = runBlocking {
        val prior = StrictLocal.on()
        try {
            StrictLocal.set(app, false)
            send(question, temporary = true)
            assertTrue(matching().isEmpty())
            send("$LIMIT. Use only the supplied data. $question")
            assertTrue(matching().isEmpty())
        } finally {
            matching().forEach { BackgroundTaskController(app).stop(it.id) }
            StrictLocal.set(app, prior)
        }
    }
}
