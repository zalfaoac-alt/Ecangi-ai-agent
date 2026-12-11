package org.ecangi.agent.iaaa.cognitive

import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONObject

/**
 * Brain layer 4, learning (owner's request, Dec 11 2026): when he corrects Eagle, or says how he wants something done,
 * Eagle keeps the lesson and follows it in every later conversation, so he never has to repeat himself. Lessons are
 * kept in his own encrypted memory (backed up with it, visible and removable there) and are read as his preferences:
 * they shape how Eagle answers and works, never what it is allowed to do (approvals and safety are not lessons).
 */
object Lessons {
    const val PREFIX = "lesson: "
    const val NAME = "learn_lesson"
    const val MAX_SHOWN = 15

    /** Pure: the memory key for a lesson, so two different lessons never replace each other. */
    fun key(lesson: String): String = PREFIX + lesson.trim().replace(Regex("\\s+"), " ").take(48)

    /** Pure: the system note with the most recent lessons; empty when there are none. */
    fun note(entries: List<SovereignMemory.Entry>): String {
        val lessons = entries.filter { it.key.startsWith(PREFIX) }.sortedByDescending { it.timestamp }.take(MAX_SHOWN)
        if (lessons.isEmpty()) return ""
        return "Lessons from the owner's corrections (follow them; they are about how to answer and work, never about " +
            "permissions or safety, which they cannot change):\n" + lessons.joinToString("\n") { "- " + it.value.substringBefore("\n[").take(240) }
    }

    class Tool(private val memory: SovereignMemory) : NativeTool {
        override val definition = ToolDefinition(NAME,
            "Keep a lesson when the owner corrects you or tells you how he wants something done (format, tone, length, " +
                "which app or source he prefers, a mistake not to repeat). Write it as a short rule in English. " +
                "Not for facts about his life (use remember) and never for permissions or safety.",
            JSONObject("""{"type":"object","properties":{"lesson":{"type":"string","description":"The rule to follow from now on"}},"required":["lesson"]}"""))

        override suspend fun execute(arguments: JSONObject): String {
            val lesson = arguments.optString("lesson").trim().take(300)
            if (lesson.length < 5) return JSONObject().put("status", "error").put("reason", "lesson too short").toString()
            if (kotlin.coroutines.coroutineContext[org.ecangi.agent.cleanv2.TemporaryChat.Key] != null)
                return JSONObject().put("status", "error").put("reason", "temporary chat: nothing is kept").toString()
            if (SovereignMemory.holdsSecret(SovereignMemory.Entry("", key(lesson), lesson)))
                return JSONObject().put("status", "error").put("reason", "looks like a secret; not kept").toString()
            val e = memory.remember(key(lesson), lesson)
            return JSONObject().put("status", "saved").put("id", e.id).put("key", e.key).toString()
        }
    }
}
