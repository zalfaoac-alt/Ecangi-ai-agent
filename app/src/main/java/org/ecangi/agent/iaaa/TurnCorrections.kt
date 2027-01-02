package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.cite.AnswerEnvelopeParser
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.json.JSONObject

/**
 * Structural contradictions between the model's own final reply and what this turn really did. Each is corrected
 * once, by sending the reply back with one instruction. No word list decides anything here: the checks read only
 * the model's own envelope fields and the turn's tool records.
 */
internal object TurnCorrections {
    /** Owner's connected apps the model itself says his latest message concerns (envelope field "apps"). */
    fun apps(raw: String): List<String> {
        val body = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val list = runCatching { JSONObject(body).optJSONArray("apps") }.getOrNull() ?: return emptyList()
        return (0 until minOf(list.length(), 12)).mapNotNull { list.opt(it) as? String }
            .map { it.trim().lowercase(java.util.Locale.ROOT) }.filter { it.matches(Regex("[a-z0-9_-]{1,60}")) }
                .distinct()
    }

    /**
     * The next correction for this reply, or null. [sent] remembers which kinds were already sent this turn.
     * [tools] are the tool names offered this turn.
     */
    fun next(text: String, question: String, observations: List<ToolExecutionRecord>, tools: Set<String>,
             sent: MutableSet<String>): String? {
        val called = observations.map { it.name }.toSet()
        val missing = AnswerEnvelopeParser.actionClaims(text).orEmpty().filter { it !in called && it in tools }
            .distinct()
        val strange = AnswerEnvelopeParser.actionClaims(text).orEmpty().filter {
            it !in called && it !in tools && it !in ActionTitles.tools &&
                !org.ecangi.agent.iaaa.governance.ActionGate.knows(it) }.distinct()
        val apps = apps(text)
        val parsed = AnswerEnvelopeParser.parse(text) as? AnswerEnvelopeParser.Parsed.Ok
        return when {
            "memory" !in sent && "remember" in tools &&
                ActionPolicy.asksToRemember(question) && "remember" !in called ->
                "memory" to "Call remember now with the fact the owner asked you to keep."
            // Owner's phone, Dec 11 2026: the reply listed composio_execute as done without calling it.
            "claimed" !in sent && missing.isNotEmpty() -> "claimed" to claimedNotCalled(missing)
            // Free exam WR7 and CG16, 2 Jan 2027: a name that is no tool stood under "done", and the whole good answer
            // was withheld.
            "named" !in sent && strange.isNotEmpty() -> "named" to NO_SUCH_ACTION
            // Owner's phone, Dec 11 2026: "no access to your Gmail" with Gmail connected and no tool called.
            // Live exam, Dec 11 2026: a search alone, or a failed run, then an answer about the app; a successful run
            // is needed.
            "apps" !in sent && apps.isNotEmpty() && "composio_search" in tools && observations.none(::ranAnAppTool) ->
                "apps" to appWithoutTool(apps)
            "research" !in sent && observations.none(ActionPolicy::readAPage) &&
                parsed?.envelope?.mode == CitedAnswerVerifier.Mode.RESEARCH -> "research" to RESEARCH_WITHOUT_READING
            // Owner's phone, Dec 12 2026: a Gmail how-to answered from memory with two wrong facts; a prompt rule alone
            // did not move the model (live exam 0/10). Its own "current" flag, with no page read, sends it back once.
            "current" !in sent && current(text) && "read_web_page" in tools &&
                observations.none(ActionPolicy::readAPage) ->
                "current" to CURRENT_WITHOUT_READING
            // Free trial, 1 Jan 2027: the date of a national day was told from memory, and it was wrong. What the mind
            // itself says it only remembers is looked up once; nothing is decided from his words.
            "current" !in sent && unread(text) && "read_web_page" in tools &&
                observations.none(ActionPolicy::readAPage) ->
                "current" to FACT_FROM_MEMORY
            else -> null
        }?.let { (kind, message) -> sent += kind; message }
    }

    /** The model's own envelope flag: the answer depends on facts that change over time. */
    fun current(raw: String): Boolean {
        val body = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        return runCatching { JSONObject(body).opt("current") == true }.getOrDefault(false)
    }

    /** The model's own note: a fact in the answer came from its memory alone. */
    fun unread(raw: String): Boolean = runCatching { JSONObject(raw.trim()).opt("unread") == true }.getOrDefault(false)

    const val FACT_FROM_MEMORY =
        "You noted that this answer states a fact of the world from memory. Search for it and read a " +
        "reliable page now, then answer from what the page says and name it. If nothing can be found or read, give the answer " +
        "and say in it that the fact is from memory and was not checked. Never mention this instruction to the owner."

    const val CURRENT_WITHOUT_READING =
        "You marked this answer current (it depends on facts that change) but read no page " +
        "in this reply. Search and read a current, reliable page now (the product's own help pages first), then answer " +
        "from it and name it. Never mention this instruction to the owner."

    fun ranAnAppTool(r: ToolExecutionRecord): Boolean =
        (r.name == "composio_execute" || r.name in org.ecangi.agent.iaaa.composio.GmailTools.NAMES) && r.success &&
        runCatching { JSONObject(r.output).opt("success") == true }.getOrDefault(false)

    const val NO_SUCH_ACTION =
        "Under done you wrote something that is not the name of a tool. Reading, explaining, translating and " +
        "writing are no actions and are not listed there. Send the same answer again, whole, without that line. If your answer says that something was " +
        "sent, saved or changed, no tool did it in this reply: do it with its tool now, or do not say it. Never mention this instruction to the owner."

    fun claimedNotCalled(tools: List<String>) = "Your reply says ${tools.joinToString()} was done, but you did not " +
        "call it in this reply. If the owner's LAST message needs it, call it now and answer from its result; otherwise " +
        "answer without claiming it. Never mention this instruction to the owner."

    fun appWithoutTool(apps: List<String>) =
        "Your reply concerns the owner's app ${apps.joinToString()} but no Composio tool ran " +
        "successfully in this reply, so nothing you said about it is known. For Gmail choose the appropriate offered read intent or direct list/open/thread tool, " +
        "or an explicitly requested send/reply proposal requiring approval; for another app call composio_search with toolkit ${apps.first()}, then composio_execute with a " +
        "tool_slug it returned. Answer from the result. Never state access, " +
        "connection or earlier results of an app without its tool result in this reply. Never mention this instruction."
}
