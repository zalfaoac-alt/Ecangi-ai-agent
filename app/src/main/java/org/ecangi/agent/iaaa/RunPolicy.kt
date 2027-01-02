package org.ecangi.agent.iaaa
import org.json.JSONObject

/**
 * The owner's rules that depend on what happened earlier in the same request.
 * - Leaks: once private data is in play (recalled memory, a saved file, a document or image the owner
 *   attached), read_web_page may open without asking only an address it was given: written in the owner's
 *   question, returned by web_search, or present in a page read in this request. An address the model
 *   builds itself could carry that private data to a website, so the owner sees it in full and decides.
 * - Memory: "remember" saves without a dialog only when the owner's own question asks to remember and
 *   nothing untrusted (web pages, search results, documents, saved files, recalled memory) was read before;
 *   otherwise the owner sees the exact text and approves or denies.
 */
class RunPolicy(prompt: String) {
    private val question = ActionPolicy.userQuestion(prompt)
    private val allowed = ActionPolicy.urlsIn(question).map(ActionPolicy::normalize).toMutableSet()
    private val askedToRemember = ActionPolicy.asksToRemember(question)
    /** An attached document or image description is both private and untrusted from the first round. */
    private val attachment = question.length != prompt.length
    private var untrusted = attachment
    private var privateData = attachment
    /** Distinctive words of the private material read in this request (owner's test, Dec 11 2026). */
    private val privateWords = HashSet<String>().also { if (attachment) it += ActionPolicy.distinctWords(
        prompt.replace(question, "")) }
    private val ownWords = ActionPolicy.distinctWords(question)
    /**
     * Owner protocol: outside content (web, documents, other apps' screens, notifications) was read in this request.
     */
    private var outside = attachment
    /** Content from outside other than MCP and council answers: web, documents, other apps. */
    private var foreign = attachment
    /** Private material that did not come from an MCP server, and the servers that some of it came from. */
    private var privateElsewhere = attachment
    private val servers = HashSet<String>()
    /** Descriptions from a tool search were read: they never decide unseen what goes to another server. */
    private var found = false
    private val read = HashSet<String>()
    fun observe(name: String, record: ToolExecutionRecord) {
        // A tool may expose private/untrusted data even if it reports a failed or partial operation.
        if (!record.transportSuccess) return
        read += name
        if (name in ActionPolicy.UNTRUSTED_TOOLS || name in setOf("composio_search", "composio_connect",
            "composio_execute", "council_ask", "mcp_tools", "mcp_read", "mcp_act", "mcp_discover",
            "tool_find")) untrusted = true
        if (name in org.ecangi.agent.iaaa.governance.ApprovalPolicy.OUTSIDE_CONTENT_TOOLS) {
            outside = true
            if (!name.startsWith("mcp_") && name != "council_ask") foreign = true
            if (name == "tool_find") found = true
        }
        if (org.ecangi.agent.iaaa.governance.ResultPrivacy.mayHoldPrivate(name) && !publicResearch(name, record)) {
            val receipt = if (name in SERVER_CALLS) runCatching { JSONObject(record.output) }.getOrNull() else null
            if (receipt == null) privateElsewhere = true else servers += receipt.optString("server")
            privateData = true
            privateWords += ActionPolicy.distinctWords(receipt?.optString("untrusted_server_text") ?: record.output)
            searchApproved = false   // new private material: ask again
        }
        if (record.success) allowed += ActionPolicy.givenUrls(name, record.output).map(ActionPolicy::normalize)
    }

    /**
     * C4-AUD-01: a memory write is saved without the dialog only when the owner's own words in this question order it
     * AND the exact payload restates what he said (ActionPolicy.ownPayload); nothing untrusted was read before. Any
     * other payload, or any doubt, goes to the approval dialog, where he sees the exact key and value.
     */
    fun autoApproves(name: String, arguments: JSONObject = JSONObject()): Boolean =
        name == "remember" && askedToRemember && !untrusted && ActionPolicy.ownPayload(question, arguments)

    /** Owner protocol: whether this call asks first is decided by its risk tier (ApprovalPolicy), not by wording. */
    fun outsideContentSeen(): Boolean = outside

    /**
     * Owner protocol: null = run now, [ASK] = ask the owner first, anything else = the refusal code to return.
     * [unattended] = a scheduled run with nobody watching: what stays inside the phone runs, and everything else asks,
     * so it waits for him. [ordered] = he named this act himself before anything from outside was read.
     */
    fun gate(name: String, declaredApproval: Boolean, arguments: JSONObject = JSONObject(),
        unattended: Boolean = false, ordered: Boolean = false): String? = when {
        lookup(name, arguments, unattended) != null -> lookup(name, arguments, unattended)
        org.ecangi.agent.iaaa.governance.ApprovalPolicy.refused(name) ->
            org.ecangi.agent.iaaa.governance.ApprovalPolicy.ABSOLUTE_BAN
        org.ecangi.agent.iaaa.governance.ApprovalPolicy.tierOf(name) != null ->
            if (org.ecangi.agent.iaaa.governance.ApprovalPolicy.asksFirst(name,
                outside || org.ecangi.agent.iaaa.governance.ApprovalPolicy.othersWordsMatter(name, read), unattended,
                    ordered)) ASK else null
        unattended && acts(name, arguments) -> ASK
        // an unclassified tool keeps its declared permission
        declaredApproval && !autoApproves(name, arguments) -> ASK
        else -> null
    }

    /**
     * Looking for tools sends a description of the need outside. composio_search is refused after private or outside
     * content; tool_find shows the owner the exact text first, and one limited to the phone sends nothing.
     */
    private fun lookup(name: String, arguments: JSONObject, unattended: Boolean): String? {
        val seen = untrusted || outside || privateData
        val sends = name == "tool_find" && arguments.opt("on_phone_only") != true
        return when {
            name == "composio_search" && seen -> "COMPOSIO_UNTRUSTED_CONTEXT"
            (name == "composio_search" || sends) && unattended -> "PERMISSION_DENIED"
            sends && seen -> ASK
            else -> null
        }
    }

    /** A kept research is what websites said, unless his own remembered facts were read beside it. */
    private fun publicResearch(name: String, record: ToolExecutionRecord): Boolean =
        name == org.ecangi.agent.iaaa.library.ResearchLibraryTool.NAME &&
            !org.ecangi.agent.iaaa.library.ResearchLibraryTool.personal(record.output)

    /** An act in a connected app or on a server; a look at one is not. */
    private fun acts(name: String, arguments: JSONObject): Boolean = name == "mcp_act" || name == "composio_execute" &&
        org.ecangi.agent.iaaa.composio.ComposioMoney.doesFirst(arguments.optString("tool_slug"))

    /** What was read from outside, or written by others, before now: the record says what an act came after. */
    fun readBefore(): List<String> = (if (attachment) listOf("attachment") else emptyList()) +
        read.filter { org.ecangi.agent.iaaa.governance.ApprovalPolicy.carriesOthersWords(it) }

    companion object {
        const val ASK = "ASK_OWNER"
        private val SERVER_CALLS = setOf("mcp_read", "mcp_act")
        private val OUTBOUND = setOf("web_search", "mcp_discover", "mcp_read")
    }

    /**
     * A search after private material was read asks first only when the query carries words from that material that the
     * owner did not type himself; a general query («Lebanon generator price 2026») goes out without a card.
     * Without a query to inspect, it asks (the earlier, stricter rule).
     */
    /** Owner's phone, Dec 11 2026: after one «نفّذ», the next searches of the same request do not ask again. */
    var searchApproved = false

    fun searchNeedsApproval(name: String, arguments: JSONObject = JSONObject()): Boolean {
        // Anything the model writes toward the outside after private material was read: a search, a registry lookup,
        // the input of an automatic MCP read. The owner approves it unless it carries none of that material.
        // An automatic MCP read after private or outside content was read goes out only with the owner's approval; a
        // server may be asked again about what it said itself, never about what another one said.
        if (name == "mcp_read") return privateElsewhere || foreign ||
            servers.any { it != arguments.optString("server") }
        if (name == "mcp_discover" && found) return true
        if (name !in OUTBOUND || !privateData || (name == "web_search" && searchApproved)) return false
        val query = (if (name == "mcp_read") arguments.optJSONObject("arguments")?.toString() else
            arguments.optString("query"))
            .orEmpty().ifBlank { return name != "mcp_read" }
        return ActionPolicy.distinctWords(query).any { it in privateWords && it !in ownWords }
    }

    fun urlNeedsApproval(name: String, arguments: JSONObject): Boolean =
        name == "read_web_page" && privateData && ActionPolicy.normalize(arguments.optString("url")) !in allowed
}
