package org.ecangi.agent.e2e

import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.ChatTurn
import org.ecangi.agent.iaaa.*
import org.ecangi.agent.iaaa.cognitive.Lessons
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** The CI driver runs the two ordered methods in separate instrumentation invocations with force-stop.
 * The strict restart argument requires a different PID; a same-process suite only checks persisted state. */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class DeviceRestartContractsTest {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val marker get() = app.getSharedPreferences("device_restart_fixture", 0)
    private val rule = "Use indigo headings in synthetic device reports"
    private val owner = "Please use indigo headings in synthetic device reports"
    private fun memory(): SovereignMemory {
        org.ecangi.agent.iaaa.deepmemory.DeviceKey.init(app)
        return MemoryProvider.getOrInit { File(app.filesDir, "sovereign_memory.json") }
    }

    @Test fun aPersistRealLessonAndOwnerStop() = runBlocking {
        ScreenPolicy.attach(app)
        ScreenPolicy.resume(byOwner = true)
        val m = memory()
        var ready = false
        try {
            val receipt = withContext(PhoneIntents.Owner(owner)) {
                // Phase 12: scope and basis are required; this is a rule the owner stated for good.
                JSONObject(Lessons.Tool(m).execute(JSONObject().put("lesson", rule).put("scope", "standing")
                    .put("basis", "stated")))
            }
            assertEquals("saved", receipt.getString("status"))
            val id = receipt.getString("id")
            assertTrue(m.recallAll().any { it.id == id && it.value.contains(owner) })
            ScreenPolicy.stopAll(byOwner = true)
            assertTrue(app.getSharedPreferences("eagle_stop", 0).getBoolean("stopped", false))
            assertTrue(marker.edit().putInt("pid", Process.myPid()).putString("lesson", id).commit())
            ready = true
        } finally {
            if (!ready) {
                ScreenPolicy.resume(byOwner = true)
                m.forgetKey(Lessons.key(rule))
            }
        }
    }

    @Test fun bReloadLessonAndProveStopBlocksNewProviderCalls() = runBlocking {
        val id = requireNotNull(marker.getString("lesson", null)) { "Run stage a on the same installation first" }
        val oldPid = marker.getInt("pid", -1)
        val calls = AtomicInteger()
        val oldModel = ModelProviderFactory.modelOverride
        try {
            assertTrue(oldPid > 0)
            if (InstrumentationRegistry.getArguments().getString("eagleRequireFreshProcess") == "true")
                assertNotEquals("The restart evidence must come from another Android process", oldPid, Process.myPid())
            ScreenPolicy.attach(app)
            assertTrue("Persisted owner Stop must remain active", ScreenPolicy.stopped.get())
            ScreenPolicy.resume()
            assertTrue("A non-owner resume must not lift Stop", ScreenPolicy.stopped.get())
            MemoryProvider.resetForTests()
            val m = memory()
            val lesson = m.recallAll().single { it.id == id }
            assertEquals(rule, Lessons.rule(lesson))
            assertTrue(lesson.value.contains(owner))
            assertTrue(Lessons.note(m.recallAll()).contains(rule))
            ModelProviderFactory.modelOverride = { object : LLMProvider {
                override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                    calls.incrementAndGet()
                    return ModelTurn("Unexpected provider call")
                }
            } }
            val outcome = runCatching {
                ChatTurn.run(app, m, DenyAllAuthorizations(), "Hello fixture", emptyList())
            }
            assertTrue(outcome.exceptionOrNull() is CancellationException)
            assertEquals(0, calls.get())
        } finally {
            ModelProviderFactory.modelOverride = oldModel
            ScreenPolicy.resume(byOwner = true)
            memory().forgetKey(Lessons.key(rule))
            marker.edit().clear().commit()
        }
    }
}
