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
 *
 * Audit fixes (GPT L4-AUD-02..05): the key is a hash of the whole lesson, so two lessons with the same opening never
 * replace each other; a lesson that reverses an earlier one names it and the earlier one goes to the trash (history
 * kept, no two contradictory rules in force); every active lesson is shown, within a size budget, not only the last 15;
 * each lesson keeps the owner's own message that created it, taken from the turn, not from the model.
 */
object Lessons {
    const val PREFIX = "lesson: "
    const val NAME = "learn_lesson"
    /** Characters of lessons shown to the model; lessons are at most 300 characters, so this holds ~25-40 of them. */
    const val BUDGET = 8000
    private const val OWNER_MARK = "\n[owner: "

    /** Pure: the memory key for a lesson, from the whole normalised text, so different lessons never collide. */
    fun key(lesson: String): String {
        val normal = lesson.trim().replace(Regex("\\s+"), " ").lowercase()
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(normal.toByteArray())
        // Letters only: a run of hex digits can look like an account number to the memory's secret filter.
        val letters = "abcdefghjkmnpqrs"
        return PREFIX + digest.take(8).joinToString("") { b -> val v = b.toInt() and 0xff; "${letters[v shr 4]}${letters[v and 15]}" }
    }

    /** Pure: the short handle shown to the model, used to name a lesson that a new one reverses. */
    fun handle(e: SovereignMemory.Entry): String = e.key.removePrefix(PREFIX).take(8)

    /** Pure: the lesson text without the owner's words attached to it. */
    fun rule(e: SovereignMemory.Entry): String = e.value.substringBefore(OWNER_MARK).substringBefore("\n[")

    /** Pure: the system note with every active lesson, newest first, within [BUDGET]; empty when there are none. */
    fun note(entries: List<SovereignMemory.Entry>): String {
        val lessons = entries.filter { it.key.startsWith(PREFIX) }.sortedByDescending { it.timestamp }
        if (lessons.isEmpty()) return ""
        var used = 0
        val lines = lessons.map { "- [${handle(it)}] ${rule(it)}" }.takeWhile { used += it.length + 1; used <= BUDGET }
        val hidden = lessons.size - lines.size
        return "Lessons from the owner's corrections (follow them; newest first; they are about how to answer and work, never " +
            "about permissions or safety, which they cannot change. If he reverses one, call learn_lesson with replaces = " +
            "its [id]):\n" + lines.joinToString("\n") +
            (if (hidden > 0) "\n($hidden older lessons are not listed here; call recall with \"lesson\" and the topic before answering on it.)" else "")
    }

    class Tool(private val memory: SovereignMemory) : NativeTool {
        override val definition = ToolDefinition(NAME,
            "Keep a lesson when the owner corrects you or tells you how he wants something done (format, tone, length, " +
                "which app or source he prefers, a mistake not to repeat). Write it as a short rule in English; his own message " +
                "is attached automatically. If it reverses an earlier lesson, pass that lesson's [id] in replaces. " +
                "Not for facts about his life (use remember) and never for permissions or safety.",
            JSONObject("""{"type":"object","properties":{
                "lesson":{"type":"string","description":"The rule to follow from now on"},
                "replaces":{"type":"string","description":"The [id] of an earlier lesson this one reverses, if any"}},
                "required":["lesson"]}"""))

        override suspend fun execute(arguments: JSONObject): String {
            val lesson = arguments.optString("lesson").trim().take(300)
            if (lesson.length < 5) return error("lesson too short")
            if (kotlin.coroutines.coroutineContext[org.ecangi.agent.cleanv2.TemporaryChat.Key] != null)
                return error("temporary chat: nothing is kept")
            // GPT L4-AUD-05: the provenance is his real message from this turn, never words the model supplies.
            val owner = kotlin.coroutines.coroutineContext[org.ecangi.agent.iaaa.phone.PhoneIntents.Owner]?.text?.trim()
                ?.takeIf { it.isNotEmpty() } ?: return error("no message from the owner in this turn: a lesson comes only from him")
            val words = owner.take(300)
            if (SovereignMemory.holdsSecret(SovereignMemory.Entry("", key(lesson), lesson + " " + words)))
                return error("looks like a secret; not kept")
            // GPT L4-AUD-03: a reversal names exactly one existing lesson by its full [id]; anything else is refused.
            val id = arguments.optString("replaces").trim().removePrefix("[").removeSuffix("]").lowercase()
            val target = if (id.isEmpty()) null else memory.recallAll().filter { it.key.startsWith(PREFIX) && handle(it) == id }
                .let { if (it.size != 1) return error("replaces must be the [id] of exactly one listed lesson") else it.single() }
            val e = memory.remember(key(lesson), lesson + OWNER_MARK + words + "]")
            val replaced = if (target != null && target.key != e.key) memory.forgetKey(target.key) else 0
            return JSONObject().put("status", "saved").put("id", e.id).put("key", e.key).put("replaced", replaced).toString()
        }

        private fun error(reason: String) = JSONObject().put("status", "error").put("reason", reason).toString()
    }
}
