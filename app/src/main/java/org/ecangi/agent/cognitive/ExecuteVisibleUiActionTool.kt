package org.ecangi.agent.cognitive

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.SovereignAccessibilityService
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONObject

/**
 * Owner-requested one-action accessibility; Android service must be enabled
 * by the human user, active window must exactly match package, node must be
 * visible, non-password and identifiable. Never runs a hidden multi-step macro.
 */
class ExecuteVisibleUiActionTool : NativeTool {
    override val definition = ToolDefinition(
        "accessibility_one_action",
        "Perform exactly ONE visible UI click, scroll or text entry on a named " +
            "installed Android app when owner explicitly requests it. " +
            "Requires Android Accessibility permission; strict active-package and " +
            "visible-node matching. Stop on owner touch events when Android exposes " +
            "them. Action dispatch is NOT proof of resulting application state.",
        JSONObject("""{"type":"object","properties":{"package_name":{"type":"string"},"locator":{"type":"string"},"action":{"type":"string","enum":["click","scroll_forward","scroll_backward","type_text"]},"value":{"type":"string"}},"required":["package_name","locator","action"],"additionalProperties":false}""")
    )
    override suspend fun execute(arguments: JSONObject): String = withContext(Dispatchers.Main) {
        require(arguments.length() in 3..4)
        SovereignAccessibilityService.performOne(
            arguments.getString("package_name"), arguments.getString("locator"),
            arguments.getString("action"), arguments.optString("value")).toString()
    }
}
