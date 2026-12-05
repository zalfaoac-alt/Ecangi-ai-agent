package org.ecangi.agent.iaaa

import org.json.JSONObject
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
class RunPolicy(prompt: String, private val allowedByPlan: (String) -> Boolean = { true }) {
    private val question = ActionPolicy.userQuestion(prompt)
    private val allowed = ActionPolicy.urlsIn(question).map(ActionPolicy::normalize).toMutableSet()
    private val askedToRemember = ActionPolicy.asksToRemember(question)
    private val askedToSave = ActionPolicy.asksToSave(question)
    /** An attached document or image description is both private and untrusted from the first round. */
    private val attachment = question.length != prompt.length
    private var untrusted = attachment
    private var privateData = attachment

    fun observe(name: String, record: ToolExecutionRecord) {
        if (!record.success) return
        if (name in ActionPolicy.UNTRUSTED_TOOLS) untrusted = true
        if (name in ActionPolicy.PRIVATE_TOOLS) privateData = true
        allowed += ActionPolicy.givenUrls(name, record.output).map(ActionPolicy::normalize)
    }

    /** A write runs without a dialog only when the owner's own words asked for exactly that and nothing untrusted was read. */
    fun autoApproves(name: String): Boolean = when (name) {
        // Plan binding (GPT audit point 3): when a plan exists for his message, the write must be one of its goals.
        "remember" -> askedToRemember && !ActionPolicy.ownerForbidsPersistence(question) && !untrusted && allowedByPlan(name)
        "save_to_file" -> askedToSave && !ActionPolicy.ownerForbidsPersistence(question) && !untrusted && allowedByPlan(name)
        else -> false
    }

    fun urlNeedsApproval(name: String, arguments: JSONObject): Boolean =
        name == "read_web_page" && privateData && ActionPolicy.normalize(arguments.optString("url")) !in allowed
}

object ActionPolicy {
    /** Calls that must not repeat inside one run, even with new ids (a second "remember" would duplicate the record). */
    val REPEATABLE_WRITES_BLOCKED = setOf("remember", "save_to_file")
    val UNTRUSTED_TOOLS = setOf("web_search", "read_web_page", "read_document", "read_saved_file", "recall", "screen_read",
        "read_calendar", "find_contact", "read_notifications", "youtube_video", "creative_insight")
    val PRIVATE_TOOLS = setOf("recall", "read_document", "read_saved_file", "screen_read",
        "read_calendar", "find_contact", "read_notifications")
    const val URL_NOT_ALLOWED = "URL_NOT_FROM_SEARCH_OR_USER_DENIED"

    private val NO_PERSISTENCE = Regex(
        """(?iu)(?<!\p{L})(?:do not|don['’]t|never)\s+(?:save|store|remember)\b|""" +
            """(?<!\p{L})(?:لا\s+(?:تحفظ|تخزّن|تخزن|تسجّل|تسجل)|ما\s+تحفظ)(?!\p{L})|""" +
            """(?<!\p{L})(?:ne\s+(?:sauvegarde|enregistre|mémorise)\s+pas|ma\s+(?:te7faz|ta7faz))(?!\p{L})"""
    )
    fun ownerForbidsPersistence(question: String): Boolean = NO_PERSISTENCE.containsMatchIn(question)

    private val SAVE = Regex(
        "(?iu)\\b(save|write (it |this )?to (a )?file|export|enregistre[rz]?|sauvegarde[rz]?)\\b|" +
            "احفظ|اكتب (ذلك |هذا )?في ملف|صدّر"
    )

    private val REMEMBER = Regex(
        "(?iu)\\b(remember|memori[sz]e|keep in mind|save (this|that|it) (to|in) (your )?memory)\\b|" +
            // "تذكر" also means "mention" ("لا تذكر اسم المؤسسة"): only a remembering form counts, never after a negation.
            "(?<!لا )(?<!ما )(?<!بدون )(?:تذكّر(?!ة)|تذكر (?=إن|أن|ان|انو|إنو|اني|إني|انه|إنه|هذا|هذه|ذلك|هيدا|هيدي))|" +
            "خليك متذكر|خلّيك متذكّر|احفظ (هذا|هذه|ذلك|في ذاكرتك)|خزّ?ن (هذا|هذه|ذلك|في ذاكرتك)|" +
            "souviens|rappelle-toi|retiens|m[ée]morise|garde en m[ée]moire")
    private val URL = Regex("https?://[^\\s<>\"'()\\[\\]]+")

    const val QUESTION_PREFIX = "User question: "
    /** Marks where the owner's own words end and the attachment block begins (audit Fahm-90 F18/C02). */
    const val OWNER_END = "\n[End of the owner's message]\n"

    /** The owner's whole message before an attachment block. Every line he wrote is kept. */
    fun ownerBlock(question: String): String = QUESTION_PREFIX + question.replace(OWNER_END, "\n") + OWNER_END

    /** FilePickerHelper puts the owner's message first, then [OWNER_END], then the attachment text. */
    fun userQuestion(prompt: String): String = when {
        !prompt.startsWith(QUESTION_PREFIX) -> prompt
        OWNER_END in prompt -> prompt.removePrefix(QUESTION_PREFIX).substringBefore(OWNER_END)
        else -> prompt.removePrefix(QUESTION_PREFIX).substringBefore('\n')
    }

    fun asksToRemember(question: String): Boolean = REMEMBER.containsMatchIn(question)

    /** Corrective register F-S01: the owner's own words asked to save a file (not a web page's or a document's words). */
    fun asksToSave(question: String): Boolean = SAVE.containsMatchIn(question)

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
