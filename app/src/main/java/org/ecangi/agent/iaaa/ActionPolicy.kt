package org.ecangi.agent.iaaa

import org.json.JSONObject
import org.ecangi.agent.iaaa.phone.PhoneIntents
import java.net.URI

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
class RunPolicy(prompt: String, suppliedPrivateContext: Boolean = false) {
    private val question = ActionPolicy.userQuestion(prompt)
    private val allowed = ActionPolicy.urlsIn(question).map(ActionPolicy::normalize).toMutableSet()
    private val askedToRemember = ActionPolicy.asksToRemember(question)
    private val literalSearch = ActionPolicy.literalSearchQuery(question)
    /** An attached document or image description is both private and untrusted from the first round. */
    private val attachment = question.length != prompt.length
    private var untrusted = attachment || suppliedPrivateContext
    private var privateData = attachment || suppliedPrivateContext

    fun observe(name: String, record: ToolExecutionRecord) {
        // A tool may expose private/untrusted data even if it reports a failed or partial operation.
        if (!record.transportSuccess) return
        if (name in ActionPolicy.UNTRUSTED_TOOLS) untrusted = true
        if (name in ActionPolicy.PRIVATE_TOOLS) privateData = true
        if (record.success) allowed += ActionPolicy.givenUrls(name, record.output).map(ActionPolicy::normalize)
    }

    fun autoApproves(name: String): Boolean = name == "remember" && askedToRemember && !untrusted

    fun searchNeedsApproval(name: String, arguments: JSONObject = JSONObject()): Boolean =
        name == "web_search" && privateData && (literalSearch == null || arguments.length() != 1 ||
            (arguments.opt("query") as? String)?.trim() != literalSearch)

    fun urlNeedsApproval(name: String, arguments: JSONObject): Boolean =
        name == "read_web_page" && privateData && ActionPolicy.normalize(arguments.optString("url")) !in allowed
}

object ActionPolicy {
    val PRIVATE_TOOLS = setOf(
        "recall", "read_document", "read_saved_file", "screen_read",
        "read_calendar", "find_contact", "read_notifications",
        "photos_find", "photos_albums", "photos_duplicates", "photos_describe",
        // Titles, plans, reminders, project goals, and task reports are owner data.
        "project_list", "project_brief", "project_update", "task_status", "task_start", "goal_plan", "list_schedules"
    )
    val UNTRUSTED_TOOLS = PRIVATE_TOOLS + setOf("web_search", "read_web_page", "youtube_video")
    const val URL_NOT_ALLOWED = "URL_NOT_FROM_SEARCH_OR_USER_DENIED"

    private val REMEMBER = Regex(
        "(?iu)\\b(remember|memori[sz]e|keep in mind|save (this|that|it) (to|in) (your )?memory)\\b|" +
            "تذكّ?ر(?!ة)|احفظ (هذا|هذه|ذلك|في ذاكرتك)|خزّ?ن (هذا|هذه|ذلك|في ذاكرتك)|" +
            "souviens|rappelle-toi|retiens|m[ée]morise|garde en m[ée]moire")
    // A direct instruction with an explicit payload delimiter can authorize exactly that query.
    // Don't inherit this authority from history, model text, translation, or an inferred correction.
    private val EXACT_SEARCH = Regex("""(?iu)^(?:search (?:the web|online) for|ابحث (?:على الويب|على الإنترنت) عن|cherche(?:r)? sur (?:le web|internet))\s*[:：]\s*(.+)$""")
    fun literalSearchQuery(question: String): String? =
        EXACT_SEARCH.matchEntire(question.trim())?.groupValues?.get(1)?.trim()
            ?.takeIf { it.length in 2..200 && org.ecangi.agent.iaaa.governance.OutboundPolicy.forSearch(it) == it }

    private val URL = Regex("https?://[^\\s<>\"'()\\[\\]]+")

    /** FilePickerHelper puts "User question: ..." first and the attachment text after it. */
    fun userQuestion(prompt: String): String =
        if (prompt.startsWith("User question: ")) prompt.removePrefix("User question: ").substringBefore('\n')
        else prompt

    private val DIRECT_MEMORY_PREFIX = Regex(
        """(?iu)\s*(?:(?:eagle|إيجل|ايجل)\s*[,،:]\s*|(?:please|من فضلك|لو سمحت|s['’]il (?:te|vous) plaît)\s+)*"""
    )

    fun asksToRemember(question: String): Boolean {
        val words = PhoneIntents.unquotedOwnerWords(question)
        val imperative = REMEMBER.find(words) ?: return false
        return !words.trimEnd().endsWith("?") && !words.trimEnd().endsWith("؟") &&
            DIRECT_MEMORY_PREFIX.matches(words.substring(0, imperative.range.first))
    }

    fun urlsIn(text: String): List<String> = URL.findAll(text).map { it.value.trimEnd('.', ',', ';', ':', '!', '?') }.toList()

    /** Addresses a tool result handed over: search result links, and links written in a page's text. */
    fun givenUrls(name: String, output: String): List<String> = when (name) {
        "web_search" -> searchResultUrls(output)
        "read_web_page" -> try { urlsIn(JSONObject(output).optString("text")) } catch (_: Exception) { emptyList() }
        else -> emptyList()
    }

    fun searchResultUrls(output: String): List<String> = try {
        val rows = JSONObject(output).optJSONArray("results")
        if (rows == null) emptyList() else (0 until rows.length()).mapNotNull { i ->
            rows.optJSONObject(i)?.optString("url")?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
        }
    } catch (_: Exception) { emptyList() }

    /** Same page despite cosmetic differences: scheme/host case, fragment, one trailing slash. */
    fun normalize(url: String): String {
        val trimmed = url.trim()
        return try {
            val u = URI(trimmed)
            val scheme = u.scheme?.lowercase() ?: return trimmed
            val host = u.host?.lowercase() ?: return trimmed
            val path = (u.rawPath ?: "").let { if (it.length > 1) it.trimEnd('/') else "" }
            val query = u.rawQuery?.let { "?$it" } ?: ""
            val port = if (u.port == -1) "" else ":" + u.port
            "$scheme://$host$port$path$query"
        } catch (_: Exception) { trimmed }
    }
}
