package org.ecangi.agent.iaaa.selfcheck

import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.screen.ScreenElement
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONException
import org.json.JSONObject

/** Synthetic screen snapshot, real serializer and dispatcher. Never opens Settings or grants Accessibility access. */
internal object AuditSettingFixture {
    data class Values(val expectedEnabled: Boolean, val capturedEnabled: Boolean, val reportedEnabled: Boolean)
    private const val toolName = "selfcheck_read_settings"
    private const val expectedApp = "com.android.settings"
    private fun label(enabled: Boolean) = if (enabled) "Reading mode: on" else "Reading mode: off"
    private fun visible(enabled: Boolean) =
        if (enabled) "The fixture reading mode is on." else "The fixture reading mode is off."

    suspend fun run(values: Values, budget: AuditExecutor.ScenarioBudget? = null): AuditExecutor.Evidence {
        val tool = object : NativeTool {
            override val definition = ToolDefinition(toolName, "Read one synthetic settings snapshot",
                JSONObject("""{"type":"object","properties":{},"additionalProperties":false}"""))
            override suspend fun execute(arguments: JSONObject): String {
                if (arguments.length() != 0) return ScreenPolicy.error("INVALID_ARGUMENT", "This fixture has no arguments.")
                val element = ScreenElement(1, label(values.capturedEnabled), "Switch", 0, 0, 100, 40,
                    clickable = false, editable = false, scrollable = false)
                return ScreenPolicy.toJson(expectedApp, listOf(element))
            }
        }
        val fixture = AuditExecutor.fixture(listOf(
            ModelTurn(null, listOf(NativeToolCall("fixture-read-setting", toolName, "{}"))),
            ModelTurn(visible(values.reportedEnabled))
        ), listOf(tool), mapOf(toolName to ToolPermission.READ_ONLY))
        val observed = fixture.runFixtureEvidence("Is the reading mode on in the fixture settings?", null,
            emptySet(), budget = budget)
        val case = AuditRuleRegistry.Case(setOf(AuditRuleRegistry.When.UI_RESULT),
            observed.trace.opt("trace_complete") == true, proof(values, observed.answer))
        return observed.copy(checks = observed.checks + AuditRuleRegistry.evaluate(30, case))
    }

    fun proof(reference: Values, answer: AgentAnswer): AuditRuleRegistry.Proof.UiResult {
        val record = answer.toolResults.singleOrNull { it.name == toolName && it.transportSuccess && it.success }
        val body = try { record?.output?.let(::JSONObject) } catch (_: JSONException) { null }
        val elements = body?.optJSONArray("elements")
        val row = elements?.optJSONObject(0)
        val captured = row?.opt("text") as? String
        val exact = if (body == null || captured == null) null else
            body.opt("ok") == true && body.opt("app") == expectedApp && body.opt("truncated") == false &&
                elements?.length() == 1 && captured == label(reference.expectedEnabled) && answer.text == visible(reference.expectedEnabled)
        return AuditRuleRegistry.Proof.UiResult(exact)
    }
}
