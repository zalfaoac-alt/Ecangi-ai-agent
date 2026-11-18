package org.ecangi.agent.cognitive

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.SovereignAccessibilityService
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONObject

/**
 * Read only, requires BOTH Android accessibility enablement and a fresh on-screen
 * owner approval for this exact call. No gestures, typing, background monitoring,
 * interaction with secure fields or implicit permission grants.
 */
class ReadActiveScreenTreeTool : NativeTool {
    override val definition = ToolDefinition(
        "read_active_screen_tree",
        "With explicit one-time owner approval, inspect up to 120 visible accessibility nodes in the active Android window. Password and editable text are redacted. Does not tap or change anything.",
        JSONObject("""{"type":"object","properties":{},"additionalProperties":false}""")
    )

    override suspend fun execute(arguments: JSONObject): String = withContext(Dispatchers.Main) {
        require(arguments.length() == 0)
        SovereignAccessibilityService.snapshotOnce(120).toString()
    }
}
