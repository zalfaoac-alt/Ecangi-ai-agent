package org.ecangi.agent.e2e

import android.app.UiAutomation
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.ai.type.FunctionCallPart
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.JsonPrimitive
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.cleanv2.VoiceSettings
import org.ecangi.agent.iaaa.*
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.screen.EagleAccessibilityService
import org.ecangi.agent.iaaa.screen.ScreenModule
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.voice.live.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Android emulator integration: actual ChatTurn, actual open_app/screen_read/arithmetic,
 * scripted model only. Does NOT use personal files, credentials, or live Google audio.
 */
@RunWith(AndroidJUnit4::class)
class LiveCommandCoreEndToEndTest : InstrumentationBase() {
    private val calls = mutableListOf<Pair<String, JSONObject>>()

    private fun shell(automation: UiAutomation, command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use {
            it.readBytes().toString(Charsets.UTF_8).trim()
        }

    private class ScriptedCore(private val evidence: MutableList<Pair<String, JSONObject>>,
        private val researchEntered: CompletableDeferred<Unit>? = null,
        private val releaseResearch: CompletableDeferred<Unit>? = null) : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            val rows = (0 until messages.length()).mapNotNull { messages.optJSONObject(it) }
            val idx = rows.indexOfLast { it.optString("role") == "user" }
            val q = rows.getOrNull(idx)?.optString("content").orEmpty()
            if (q.contains("Research request: Research in the background about audit fixture")) {
                requireNotNull(researchEntered).complete(Unit)
                requireNotNull(releaseResearch).await()
                return ModelTurn("""{"queries":[]}""", finishReason = "stop")
            }
            val result = rows.drop(idx + 1).lastOrNull { it.optString("role") == "tool" }
            val (name, args) = when {
                q.contains("Open Settings", true) -> "open_app" to JSONObject().put("name", "Settings")
                q.contains("visible elements", true) -> "screen_read" to JSONObject()
                q.contains("3 plus 5", true) -> "arithmetic" to JSONObject().put("operation", "add").put("a", 3).put("b", 5)
                else -> return answer("I could not identify the fixture request.")
            }
            if (result == null) return ModelTurn(null, listOf(NativeToolCall("fixture-$name", name, args.toString())), finishReason = "tool_calls")
            val raw = JSONObject(result.getString("content")).getString("output")
            val output = JSONObject(raw)
            evidence += name to output
            return when(name) {
                "open_app" -> answer(if (output.optBoolean("ok") && output.optString("app") == "com.android.settings")
                    "Settings is open." else "I could not verify that Settings opened.")
                "screen_read" -> answer(if (output.optBoolean("ok"))
                    "I observed ${output.optJSONArray("elements")?.length() ?: 0} visible elements." else "The screen could not be read.")
                else -> answer("The result is ${output.optDouble("result")}.")
            }
        }
        private fun answer(value: String) = ModelTurn(JSONObject().put("mode", "chat")
            .put("answer", value).put("citations", JSONArray()).toString(), finishReason = "stop")
    }

    @Test fun openReadAndCalculateAcrossActivityChangeUseTheActualCore() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext.applicationContext
        val automation = inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val previous = shell(automation, "settings --user current get secure enabled_accessibility_services")
        val previousEnabled = shell(automation, "settings --user current get secure accessibility_enabled")
        val component = context.packageName + "/org.ecangi.agent.iaaa.screen.EagleAccessibilityService"
        val enabled = (previous.takeUnless { it == "null" || it.isBlank() }?.split(":").orEmpty() + component).distinct().joinToString(":")
        // UiAutomation.executeShellCommand passes literal quotes to settings on this runner.
        // Component tokens have no spaces and must be passed without shell quoting.
        require(enabled.matches(Regex("[A-Za-z0-9_./:$-]+")))
        require(previousEnabled in setOf("0", "1", "null"))
        val scenario = ActivityScenario.launch(CleanChatActivity::class.java)
        try {
            val manager = context.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
            val registered = manager.installedAccessibilityServiceList.any {
                it.resolveInfo.serviceInfo.packageName == context.packageName &&
                    it.resolveInfo.serviceInfo.name == EagleAccessibilityService::class.java.name
            }
            assertTrue("The Android system must discover the declared Eagle accessibility service", registered)
            shell(automation, "settings --user current put secure enabled_accessibility_services $enabled")
            shell(automation, "settings --user current put secure accessibility_enabled 1")
            val readback = shell(automation, "settings --user current get secure enabled_accessibility_services")
            assertTrue("Accessibility setting must contain the exact component: $readback", component in readback.split(":"))
            val until = SystemClock.elapsedRealtime() + 30000
            while (EagleAccessibilityService.instance == null && SystemClock.elapsedRealtime() < until) Thread.sleep(100)
            if (EagleAccessibilityService.instance == null) {
                // Test-only diagnostics, no production device settings are changed.
                android.util.Log.e("EagleAudit", shell(automation, "dumpsys accessibility").take(24000))
            }
            assertNotNull("Actual Android accessibility service must be connected (see EagleAudit)", EagleAccessibilityService.instance)
            ScreenPolicy.resume(byOwner = true)
            assertTrue(ModuleRegistry.forApp(context).setEnabled(ScreenModule.ID, true, confirmed = true))
            ModelProviderFactory.modelOverride = { ScriptedCore(calls) }
            runBlocking(Dispatchers.Default) {
                withTimeout(60000) {
                    val auth = LiveVoiceAuthority()
                    val history = mutableListOf<org.ecangi.agent.cleanv2.components.ChatMessage>()
                    val tasks = LiveTaskBroker(this, quickWaitMs = 20000)
                    var shareConfirmations = 0
                    val owner = LiveEagleOwnerUi(context, { true }, VoiceSettings.Language.ENGLISH,
                        { title, _, _ ->
                            check(title.startsWith("نتيجة Eagle")) { "Unexpected command approval for verified fixture speech" }
                            shareConfirmations++
                            true
                        }, auth, false, history, tasks, { true })
                    val responses = Channel<com.google.firebase.ai.type.FunctionResponsePart>(4)
                    val pump = LiveToolPump(owner::handle, { values -> values.forEach { responses.send(it) } })
                    val worker = launch { pump.run() }
                    try {
                        val prompts = listOf("Open Settings", "How many visible elements are there?", "Calculate 3 plus 5")
                        prompts.forEachIndexed { i, q ->
                            auth.input(q, SystemClock.elapsedRealtime())
                            pump.submit(listOf(FunctionCallPart("ask_eagle", mapOf("question" to JsonPrimitive(q)), "android-$i")))
                            val reply = responses.receive()
                            assertEquals("android-$i", reply.id)
                            assertEquals("ANSWER", (reply.response["status"] as JsonPrimitive).content)
                            // Opening the app must return without a second share dialog, then later
                            // screen-reading and arithmetic still require their normal disclosure consent.
                            assertEquals(i, shareConfirmations)
                            if (i == 0) assertEquals(LiveOpenStatus.from(calls.filter { it.first == "open_app" }.map {
                                ToolExecutionRecord("open", it.first, true, it.second.toString())
                            }), (reply.response["answer"] as JsonPrimitive).content)
                            auth.nextTurn()
                        }
                        assertEquals(prompts, history.filter { it.role == "user" }.map { it.content })
                        assertTrue(calls.any { it.first == "open_app" && it.second.optBoolean("ok") &&
                            it.second.optString("app") == "com.android.settings" })
                        assertTrue(calls.any { it.first == "screen_read" && it.second.optBoolean("ok") &&
                            it.second.optString("app") == "com.android.settings" &&
                            (it.second.optJSONArray("elements")?.length() ?: 0) > 0 })
                        assertTrue(calls.any { it.first == "arithmetic" && it.second.optDouble("result") == 8.0 })
                    } finally { tasks.close(); pump.close(); worker.cancelAndJoin(); responses.close() }
                }
            }
            // Actual production adapter and actual phone core, while the separate read-only
            // research lane is deliberately stalled before any network access.
            val researchEntered = CompletableDeferred<Unit>()
            val releaseResearch = CompletableDeferred<Unit>()
            ModelProviderFactory.modelOverride = { ScriptedCore(calls, researchEntered, releaseResearch) }
            runBlocking(Dispatchers.Default) {
                withTimeout(60000) {
                    val auth = LiveVoiceAuthority()
                    val tasks = LiveTaskBroker(this, quickWaitMs = 1200)
                    val history = mutableListOf<org.ecangi.agent.cleanv2.components.ChatMessage>()
                    val owner = LiveEagleOwnerUi(context, { true }, VoiceSettings.Language.ENGLISH,
                        { _, _, _ -> error("Unexpected duplicate approval") }, auth, true, history, tasks, { true })
                    val responses = Channel<com.google.firebase.ai.type.FunctionResponsePart>(4)
                    val pump = LiveToolPump(owner::handle, { values -> values.forEach { responses.send(it) } })
                    val worker = launch { pump.run() }
                    var seq = 0
                    suspend fun request(q: String): com.google.firebase.ai.type.FunctionResponsePart {
                        auth.input(q, SystemClock.elapsedRealtime())
                        val id = "isolation-" + (++seq)
                        pump.submit(listOf(FunctionCallPart("ask_eagle", mapOf("question" to JsonPrimitive(q)), id)))
                        val reply = responses.receive()
                        assertEquals(id, reply.id)
                        auth.nextTurn()
                        return reply
                    }
                    fun status(r: com.google.firebase.ai.type.FunctionResponsePart) =
                        (r.response["status"] as JsonPrimitive).content
                    try {
                        val first = request("Research in the background about audit fixture")
                        assertEquals("RUNNING", status(first))
                        researchEntered.await()
                        assertFalse("Research must still be blocked", releaseResearch.isCompleted)
                        val countBefore = calls.count { it.first == "arithmetic" }
                        var second = request("Calculate 3 plus 5")
                        while (status(second) in setOf("RUNNING", "QUEUED")) {
                            delay(150)
                            second = request("result of task 2")
                        }
                        assertEquals("ANSWER", status(second))
                        assertEquals(countBefore + 1, calls.count { it.first == "arithmetic" })
                        assertTrue(calls.last { it.first == "arithmetic" }.second.optDouble("result") == 8.0)
                        assertFalse("Independent core must finish before the research gate opens", releaseResearch.isCompleted)
                        assertEquals("RUNNING", status(request("status of task 1")))
                        releaseResearch.complete(Unit)
                        var terminal = request("result of task 1")
                        while (status(terminal) in setOf("RUNNING", "QUEUED")) {
                            delay(100)
                            terminal = request("result of task 1")
                        }
                        // The fixture deliberately returned no web queries; a successful report would be false.
                        assertEquals("CORE_UNAVAILABLE", status(terminal))
                    } finally { releaseResearch.complete(Unit); tasks.close(); pump.close(); worker.cancelAndJoin(); responses.close() }
                }
            }
        } finally {
            ModelProviderFactory.modelOverride = null
            if (previous == "null" || previous.isBlank()) shell(automation, "settings --user current delete secure enabled_accessibility_services")
            else shell(automation, "settings --user current put secure enabled_accessibility_services $previous")
            if (previousEnabled == "null") shell(automation, "settings --user current delete secure accessibility_enabled")
            else shell(automation, "settings --user current put secure accessibility_enabled $previousEnabled")
            scenario.close()
        }
    }
}
