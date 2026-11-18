package org.ecangi.agent.iaaa

import org.ecangi.agent.visionaction.ApprovedTapAccessibilityService
import org.json.JSONObject

/** No window contents or screenshots leave the device in this check. */
class DeviceScreenReadinessTool : NativeTool {
    override val definition = ToolDefinition(
        "inspect_screen_assistance_readiness",
        "Check whether the user's one-tap Android Accessibility service is presently connected. One-shot screenshot capture remains owner-initiated through the Vision panel and requires Android consent; actions require separate visible approval.",
        JSONObject("""{"type":"object","properties":{},"required":[],"additionalProperties":false}""")
    )
    override suspend fun execute(arguments: JSONObject): String {
        require(arguments.length() == 0)
        return JSONObject().put("accessibility_connected",
                ApprovedTapAccessibilityService.available())
            .put("screenshot_captured", false)
            .put("tap_dispatched", false)
            .put("user_action", "Open Vision in Ignacio, consent to one screenshot, review the proposed target and approve one tap.")
            .toString()
    }
}
