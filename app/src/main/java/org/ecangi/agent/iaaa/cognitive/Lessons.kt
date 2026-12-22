package org.ecangi.agent.iaaa.cognitive

import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.selfimprove.FailureLog
import org.json.JSONObject

/**
 * Brain layer 4, learning (owner's request, Dec 11 2026): when he corrects Eagle, or says how he wants something done,
 * Eagle keeps the lesson and follows it in every later conversation, so he never has to repeat himself. Lessons are
 * kept in his own encrypted memory (backed up and restored with it, visible and removable there) and are read as his
 * preferences: they shape how Eagle answers and works, never what it is allowed to do. Approvals, red lines and the
 * tool tiers live in governance code that never reads lessons, so no lesson can widen Eagle's authority.
 *
 * Audit fixes (GPT L4-AUD-02..05): the key is a hash of the whole lesson, so two lessons with the same opening never
 * replace each other; a lesson that reverses an earlier one names it and the earlier one goes to the trash (history
 * kept, no two contradictory rules in force); every active lesson is shown, within a size budget; each lesson keeps
 * the owner's own message that created it, taken from the turn, not from the model.
 *
 * Phase 12 (Learning & Autonomy, Dec 21 2026), on the same store, no second memory:
 * - scope: a request for this time only is answered and never kept (scope = this_request saves nothing);
 * - basis: what he said is a rule; what Eagle concluded is kept apart as a possible preference, not obeyed as a rule;
 * - kind: preference, correction, or experience (what worked or failed when doing a task);
 * - newest wins: lessons are listed newest first and the note says the newer one wins a conflict;
 * - review: every lesson shows an [id]; he can cancel one (action = cancel, to the trash, restorable) or replace it;
 * - repeated failures from the phone's own failure log are shown so the same mistake is not made again.
 */
object Lessons {
    const val PREFIX = "lesson: "
    const val NAME = "learn_lesson"
    /** Characters of lessons shown to the model; lessons are at most 300 characters, so this holds ~25-40 of them. */
    const val BUDGET = 8000
    private const val OWNER_MARK = "\n[owner: "
    /** Failures older than this are not shown; a failure seen once is not a pattern. */
    const val FAILURE_DAYS = 14L
    const val FAILURE_MIN = 2
    const val FAILURE_LINES = 5
    private const val FAILURE_KEY = 60
    /** "- [id] " before each rule, and the newline after it. */
    private const val LINE_EXTRA = 14
    private const val HEADERS = 600

    private const val RULES_HEAD = "Lessons from the owner's corrections and stated preferences (follow them; " +
        "newest first; when two disagree the newer one wins; they are about how to answer and work, never about " +
        "permissions or safety, which they cannot change. If he reverses one, call learn_lesson with replaces = its " +
        "[id]; if he says to drop one, call learn_lesson with action cancel and its [id]):\n"
    private const val POSSIBLE_HEAD = "Possible preferences you inferred (not confirmed by him: never treat them " +
        "as his rule; use them only as a hint, and ask him when it matters):\n"
    private const val EXPERIENCE_HEAD = "Experience from earlier tasks (what worked and what failed; prefer what " +
        "worked, do not repeat what failed):\n"
    private const val FAILURES_HEAD = "Repeated failures on this phone in the last "
    private const val NOTE_PREFIX = 30
    private const val AUTHORITY_LINE = "You may suggest things he did not ask for when these lessons make them " +
        "useful, but only suggest: acting still needs his order and the usual approvals."

    enum class Kind { PREFERENCE, CORRECTION, EXPERIENCE }
    enum class Basis { STATED, INFERRED }

    /** Pure: the memory key for a lesson, from the whole normalised text, so different lessons never collide. */
    fun key(lesson: String): String {
        val normal = lesson.trim().replace(Regex("\\s+"), " ").lowercase()
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(normal.toByteArray())
        // Letters only: a run of hex digits can look like an account number to the memory's secret filter.
        val letters = "abcdefghjkmnpqrs"
        return PREFIX + digest.take(8).joinToString("") { b ->
            val v = b.toInt() and 0xff
            "${letters[v shr 4]}${letters[v and 15]}"
        }
    }

    /** Pure: the short handle shown to the model, used to name a lesson that a new one reverses or cancels. */
    fun handle(e: SovereignMemory.Entry): String = e.key.removePrefix(PREFIX).take(8)

    /** Pure: the lesson text without the owner's words or tags attached to it. */
    fun rule(e: SovereignMemory.Entry): String = e.value.substringBefore(OWNER_MARK).substringBefore("\n[")

    /** Pure: the lesson's kind; lessons kept before phase 12 carry no tag and were corrections. */
    fun kind(e: SovereignMemory.Entry): Kind =
        tag(e, "kind")?.let { t -> Kind.entries.firstOrNull { it.name.equals(t, true) } } ?: Kind.CORRECTION

    /** Pure: what the lesson rests on; untagged lessons were stated by him. */
    fun basis(e: SovereignMemory.Entry): Basis =
        tag(e, "basis")?.let { t -> Basis.entries.firstOrNull { it.name.equals(t, true) } } ?: Basis.STATED

    private fun tag(e: SovereignMemory.Entry, name: String): String? =
        Regex("\\n?\\[$name: ([a-z_]+)]").find(e.value.substringBefore(OWNER_MARK))?.groupValues?.get(1)

    /** Pure: the stored value: the rule, its tags, then his own words. */
    internal fun value(lesson: String, kind: Kind, basis: Basis, owner: String): String =
        lesson + "\n[kind: ${kind.name.lowercase()}][basis: ${basis.name.lowercase()}]" + OWNER_MARK + owner + "]"

    /** Pure: repeated failures of the last [FAILURE_DAYS] days, most frequent first, keys and counts only. */
    fun failureLines(events: List<FailureLog.Event>, now: Long): List<String> {
        val since = now - java.util.concurrent.TimeUnit.DAYS.toMillis(FAILURE_DAYS)
        val groups = events.filter { it.time in since..now }.groupBy { it.kind to it.key.take(FAILURE_KEY) }
            .filterValues { it.size >= FAILURE_MIN }.toList()
        return groups.sortedWith(compareByDescending<Pair<Any, List<FailureLog.Event>>> { it.second.size }
            .thenByDescending { g -> g.second.maxOf { it.time } })
            .take(FAILURE_LINES)
            .map { (k, v) -> "- ${k.first.name.lowercase().replace('_', ' ')} \"${k.second}\": ${v.size} times" }
    }

    /**
     * Pure: the system note with every active lesson, newest first, within [BUDGET], and the repeated failures;
     * empty when there is nothing to say.
     */
    fun note(entries: List<SovereignMemory.Entry>, failures: List<FailureLog.Event> = emptyList(),
             now: Long = System.currentTimeMillis()): String {
        val lessons = entries.filter { it.key.startsWith(PREFIX) }.sortedByDescending { it.timestamp }
        val failed = failureLines(failures, now)
        if (lessons.isEmpty() && failed.isEmpty()) return ""
        var used = HEADERS   // the section headers share the budget
        val shown = lessons.takeWhile { used += rule(it).length + LINE_EXTRA; used <= BUDGET }
        val hidden = lessons.size - shown.size
        fun lines(of: List<SovereignMemory.Entry>) = of.joinToString("\n") { "- [${handle(it)}] ${rule(it)}" }
        val rules = shown.filter { basis(it) == Basis.STATED && kind(it) != Kind.EXPERIENCE }
        val possible = shown.filter { basis(it) == Basis.INFERRED && kind(it) != Kind.EXPERIENCE }
        val experience = shown.filter { kind(it) == Kind.EXPERIENCE }
        val parts = mutableListOf<String>()
        if (rules.isNotEmpty()) parts += RULES_HEAD + lines(rules)
        if (possible.isNotEmpty()) parts += POSSIBLE_HEAD + lines(possible)
        if (experience.isNotEmpty()) parts += EXPERIENCE_HEAD + lines(experience)
        if (hidden > 0) parts += "($hidden older lessons are not listed here; " +
            "call recall with \"lesson\" and the topic before answering on it.)"
        if (failed.isNotEmpty()) parts += FAILURES_HEAD + "$FAILURE_DAYS days " +
            "(avoid the same route; try another tool or source first):\n" + failed.joinToString("\n")
        if (shown.isNotEmpty()) parts += AUTHORITY_LINE
        return parts.joinToString("\n\n")
    }

    /**
     * Pure: the lessons note among [system] messages (as Situation.attach adds it), or "" when there is none. Deep
     * research writes its final report outside the chat prompt, so it receives the note through this.
     */
    fun inSystem(system: org.json.JSONArray): String = (0 until system.length()).asSequence()
        .mapNotNull { system.optJSONObject(it)?.takeIf { m -> m.optString("role") == "system" }?.optString("content") }
        .firstOrNull { c -> noteStarts.any { c.startsWith(it) } }.orEmpty()

    private val noteStarts =
        listOf(RULES_HEAD, POSSIBLE_HEAD, EXPERIENCE_HEAD, FAILURES_HEAD).map { it.take(NOTE_PREFIX) }

    class Tool(private val memory: SovereignMemory) : NativeTool {
        override val definition = ToolDefinition(NAME, DESCRIPTION,
            JSONObject("""{"type":"object","properties":{
                "action":{"type":"string","enum":["learn","cancel"],
                    "description":"learn (default) or cancel an existing lesson"},
                "lesson":{"type":"string","description":"The rule to follow from now on"},
                "scope":{"type":"string","enum":["standing","this_request"],
                    "description":"required for learn: standing or only this request"},
                "basis":{"type":"string","enum":["stated","inferred"],
                    "description":"required for learn: stated by him or inferred by you"},
                "kind":{"type":"string","enum":["preference","correction","experience"],
                    "description":"default correction"},
                "replaces":{"type":"string",
                    "description":"The [id] of an earlier lesson this one reverses, or the one to cancel"}},
                "required":[]}"""))

        override suspend fun execute(arguments: JSONObject): String {
            val ctx = kotlin.coroutines.coroutineContext
            if (ctx[org.ecangi.agent.cleanv2.TemporaryChat.Key] != null) return error("temporary chat: nothing is kept")
            // GPT L4-AUD-05: the provenance is his real message from this turn, never words the model supplies.
            val owner = ctx[org.ecangi.agent.iaaa.phone.PhoneIntents.Owner]?.text?.trim()?.takeIf { it.isNotEmpty() }
                ?: return error("no message from the owner in this turn: a lesson comes only from him")
            val action = arguments.optString("action").trim().lowercase().ifEmpty { "learn" }
            // GPT L4-AUD-03: a reversal or cancellation names exactly one existing lesson by its full [id].
            val target = target(arguments.optString("replaces"))
            return when {
                target == null -> error("replaces must be the [id] of exactly one listed lesson")
                action == "cancel" -> cancel(target.entry)
                action == "learn" -> learn(arguments, owner.take(MAX_LESSON), target.entry)
                else -> error("action must be learn or cancel")
            }
        }

        /** The lesson named by [raw]; [Target.entry] is null when none was named; null when the name is invalid. */
        private class Target(val entry: SovereignMemory.Entry?)

        private suspend fun target(raw: String): Target? {
            val id = raw.trim().removePrefix("[").removeSuffix("]").lowercase()
            if (id.isEmpty()) return Target(null)
            val named = memory.recallAll().filter { it.key.startsWith(PREFIX) && handle(it) == id }
            return named.singleOrNull()?.let(::Target)
        }

        private suspend fun cancel(target: SovereignMemory.Entry?): String {
            target ?: return error("cancel needs the [id] of the lesson in replaces")
            return JSONObject().put("status", "cancelled").put("cancelled", memory.forgetKey(target.key)).toString()
        }

        private suspend fun learn(arguments: JSONObject, words: String, target: SovereignMemory.Entry?): String {
            val lesson = arguments.optString("lesson").trim().take(MAX_LESSON)
            // Verification fix (owner order, Dec 21 2026): scope and basis have no default. A lesson whose scope or
            // basis the model left out is refused, so an inference can never become a standing rule by omission.
            val scope = arguments.optString("scope").trim().lowercase()
            val basis = enumArg<Basis>(arguments, "basis", null)
            val kind = enumArg(arguments, "kind", Kind.CORRECTION)
            return when {
                lesson.length < MIN_LESSON -> error("lesson too short")
                scope !in setOf("standing", "this_request") -> error("scope is required: standing or this_request")
                // A request for this time only is followed now and never becomes a rule.
                scope == "this_request" -> JSONObject().put("status", "not_kept")
                    .put("reason", "applies to this request only; follow it now, nothing is kept").toString()
                basis == null -> error("basis is required: stated (he said it) or inferred (you concluded it)")
                kind == null -> error("kind must be preference, correction or experience")
                SovereignMemory.holdsSecret(SovereignMemory.Entry("", key(lesson), "$lesson $words")) ->
                    error("looks like a secret; not kept")
                else -> save(lesson, kind, basis, words, target)
            }
        }

        private suspend fun save(lesson: String, kind: Kind, basis: Basis, words: String,
                                 target: SovereignMemory.Entry?): String {
            val e = memory.remember(key(lesson), value(lesson, kind, basis, words))
            val replaced = if (target != null && target.key != e.key) memory.forgetKey(target.key) else 0
            return JSONObject().put("status", "saved").put("id", e.id).put("key", e.key).put("replaced", replaced)
                .put("basis", basis.name.lowercase()).put("kind", kind.name.lowercase()).toString()
        }

        private inline fun <reified T : Enum<T>> enumArg(arguments: JSONObject, name: String, default: T?): T? {
            val raw = arguments.optString(name).trim()
            if (raw.isEmpty()) return default
            return enumValues<T>().firstOrNull { it.name.equals(raw, ignoreCase = true) }
        }

        private fun error(reason: String) = JSONObject().put("status", "error").put("reason", reason).toString()

        private companion object {
            const val MAX_LESSON = 300
            const val MIN_LESSON = 5
            const val DESCRIPTION =
                "Keep a lesson so you do better in later conversations: when the owner corrects you, tells you " +
                "how he wants something done from now on (format, tone, length, which app or source he prefers, " +
                "a mistake not to repeat), or when a task taught you what works or fails. Write it as a short " +
                "rule in English; his own message is attached automatically. scope (required): standing = from " +
                "now on; this_request = only for the current request (then nothing is kept; just follow it now). " +
                "basis (required for standing): " +
                "stated = he said it; inferred = you concluded it (kept as a possible preference, not a rule). " +
                "kind: preference, correction or experience. If it reverses an earlier lesson, pass that " +
                "lesson's [id] in replaces. To drop a lesson he no longer wants, action cancel with its [id] in " +
                "replaces. Not for facts about his life (use remember) and never for permissions or safety."
        }
    }
}
