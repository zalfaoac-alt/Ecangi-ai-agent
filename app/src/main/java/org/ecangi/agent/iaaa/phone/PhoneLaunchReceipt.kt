package org.ecangi.agent.iaaa.phone

import org.ecangi.agent.iaaa.execution.StepVerifier
import org.ecangi.agent.iaaa.execution.StepVerifier.Status
import org.json.JSONObject

/** Proof of handoff/observed window only, never proof of a third-party effect. */
internal object PhoneLaunchReceipt {
    const val SCHEMA = "phone-activity-handoff-v1"
    private val tools = setOf("compose_message", "dial", "navigate", "find_nearby", "set_alarm", "set_timer", "add_calendar_event", "open_app")
    fun supports(tool: String) = tool in tools
    data class Reading(val target: String, val foregroundConfirmed: Boolean)

    fun create(target: String, seen: Boolean): String = JSONObject().put("receipt", SCHEMA)
        .put("target", target).put("launch_requested", true).put("foreground_confirmed", seen)
        .put("effect_verified", false).put("note", "Do not retry automatically. The external action is not verified.").toString()

    fun parse(tool: String, j: JSONObject?): Reading? {
        if (j == null || j.opt("receipt") != SCHEMA || j.has("error") || j.opt("ok") == false ||
            j.opt("launch_requested") != true || j.opt("effect_verified") != false || j.has("opened")) return null
        val target = j.opt("target") as? String ?: return null
        val foreground = j.opt("foreground_confirmed") as? Boolean ?: return null
        val valid = when (tool) {
            "compose_message" -> target in setOf("WhatsApp message", "SMS", "e-mail")
            "open_app" -> target == "app"
            "dial" -> target == "dialer"
            "navigate", "find_nearby" -> target == "maps"
            "add_calendar_event" -> target == "calendar event"
            "set_alarm" -> target.startsWith("alarm ") && PhoneIntents.timeOfDay(target.removePrefix("alarm ")) != null
            "set_timer" -> target.startsWith("timer ") && target.endsWith("s") &&
                (target.removePrefix("timer ").removeSuffix("s").toIntOrNull() ?: 0) in 1..86_400
            else -> false
        }
        return if (valid) Reading(target, foreground) else null
    }

    fun verdict(tool: String, j: JSONObject): StepVerifier.Verdict {
        if (j.has("error") || j.opt("ok") == false) return StepVerifier.Verdict(Status.FAILED, "phone launch failed")
        val reading = parse(tool, j) ?: return StepVerifier.Verdict(Status.UNCONFIRMED, "invalid phone handoff receipt")
        return if (reading.foregroundConfirmed) StepVerifier.Verdict(Status.EXECUTED, "target window observed; external effect unverified")
        else StepVerifier.Verdict(Status.UNCONFIRMED, "launch requested; target window not confirmed")
    }
}
