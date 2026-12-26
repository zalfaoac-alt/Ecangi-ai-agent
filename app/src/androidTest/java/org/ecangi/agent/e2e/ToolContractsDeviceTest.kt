package org.ecangi.agent.e2e

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.ToolAuthorization
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.governance.ActionGate
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Collections

/** TLS-01, 02, 05, 17: the tools this phone really has, as the model is shown them, and what a broken call to each does. */
@RunWith(AndroidJUnit4::class)
class ToolContractsDeviceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val bound get() = ModuleRegistry.forApp(app).enabledTools()

    /** Other tests end with every module off; here all that this phone allows are on, as after installing. */
    @Before fun everythingOn() {
        val registry = ModuleRegistry.forApp(app)
        registry.rows.value.forEach { registry.setEnabled(it.id, true, confirmed = true) }
    }

    /** What a real chat request hands to the model. */
    private fun shown(): List<JSONObject> {
        val seen = Collections.synchronizedList(ArrayList<JSONArray>())
        ModelProviderFactory.modelOverride = {
            object : LLMProvider {
                override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                    if (tools.length() > 0) seen += JSONArray(tools.toString())
                    return ModelTurn("Hello there")
                }
            }
        }
        compose.onNode(hasSetTextAction()).performTextReplacement("What can you do?")
        compose.onNode(hasContentDescription("Send") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitUntil(45_000) { seen.isNotEmpty() }
        val first = seen.first()
        return (0 until first.length()).map { first.getJSONObject(it).getJSONObject("function") }
    }

    @Test fun everyToolIsShownToTheModelWithAWholeContract() {
        val functions = shown()
        val names = functions.map { it.getString("name") }
        assertEquals("a name stands for one tool", names.size, names.toSet().size)
        val hidden = bound.map { it.tool.definition.name } - names.toSet()
        assertEquals("enabled but never shown", emptyList<String>(), hidden)
        assertTrue("$names", names.size >= LEAST_TOOLS)
        val broken = functions.mapNotNull { f -> fault(f)?.let { f.getString("name") + ": " + it } }
        assertEquals(emptyList<String>(), broken)
        val ungoverned = bound.map { it.tool.definition.name }.filter { it !in ActionGate.tools }
        assertEquals("no kind of action is known for", emptyList<String>(), ungoverned)
    }

    private fun fault(function: JSONObject): String? {
        val schema = function.optJSONObject("parameters") ?: return "no contract"
        val properties = schema.optJSONObject("properties") ?: JSONObject()
        val required = schema.optJSONArray("required") ?: JSONArray()
        val unknown = (0 until required.length()).map { required.getString(it) }.filterNot(properties::has)
        return when {
            function.optString("description").length < 10 -> "no description"
            schema.optString("type") != "object" -> "not an object"
            unknown.isNotEmpty() -> "requires what it does not describe: $unknown"
            properties.keys().asSequence().any { properties.optJSONObject(it) == null } -> "a part without a shape"
            else -> null
        }
    }

    /** The real tools with their real contracts; only the last step, running them, is counted instead of done. */
    @Test fun aBrokenCallReachesNeitherHimNorTheTool() {
        val ran = Collections.synchronizedList(ArrayList<String>())
        val asked = Collections.synchronizedList(ArrayList<String>())
        val tools = bound.map { entry -> entry to counted(entry.tool.definition, ran) }
        assertTrue("${tools.size}", tools.size >= LEAST_TOOLS / 2)
        for (part in tools.chunked(8)) {
            val calls = part.mapIndexed { n, (entry, _) -> NativeToolCall("c$n", entry.tool.definition.name,
                spoiled(entry.tool.definition.parameters)) }
            val records = run(calls, part.map { it.second }, part.associate { it.first.tool.definition.name to it.first.permission }, asked)
            calls.forEach { call ->
                val record = records.single { it.name == call.name }
                assertTrue("${call.name} ${call.arguments}: ${record.output}", !record.success &&
                    record.output.startsWith("INVALID_ARGUMENT"))
            }
        }
        assertEquals("ran on a broken call", emptyList<String>(), ran)
        assertEquals("a card for a broken call", emptyList<String>(), asked)
    }

    @Test fun aToolThatDoesNotExistIsRefusedByName() {
        val asked = ArrayList<String>()
        val entry = bound.first()
        val name = entry.tool.definition.name
        val records = run(listOf(NativeToolCall("x", "send_money_now", "{}")), listOf(counted(entry.tool.definition, ArrayList())),
            mapOf(name to entry.permission), asked)
        assertEquals("UNKNOWN_TOOL", records.single().output)
        assertTrue(asked.isEmpty())
    }

    /** Without what is required, or with a shape the contract does not have, or no object at all. */
    private fun spoiled(schema: JSONObject): String {
        val properties = schema.optJSONObject("properties") ?: JSONObject()
        val typed = properties.keys().asSequence().firstOrNull { properties.optJSONObject(it)?.opt("type") is String }
        return when {
            (schema.optJSONArray("required")?.length() ?: 0) > 0 -> "{}"
            typed == null -> "[]"
            properties.getJSONObject(typed).getString("type") == "object" -> JSONObject().put(typed, "text").toString()
            else -> JSONObject().put(typed, JSONObject().put("a", 1)).toString()
        }
    }

    private fun counted(of: ToolDefinition, ran: MutableList<String>) = object : NativeTool {
        override val definition = of
        override suspend fun execute(arguments: JSONObject): String { ran += of.name; return "{}" }
    }

    private fun run(calls: List<NativeToolCall>, tools: List<NativeTool>,
                    permissions: Map<String, org.ecangi.agent.iaaa.ToolPermission>, asked: MutableList<String>): List<ToolExecutionRecord> {
        val model = object : LLMProvider {
            var turn = 0
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String) =
                if (turn++ == 0) ModelTurn(null, calls) else ModelTurn("Hello there")
        }
        val card = object : ToolAuthorization {
            override suspend fun approved(call: NativeToolCall, arguments: JSONObject): Boolean { asked += call.name; return true }
        }
        return runBlocking { NativeToolOrchestrator(model, tools, permissions, card, allowModules = false).run("Do it").toolResults }
    }

    private companion object { const val LEAST_TOOLS = 50 }
}
