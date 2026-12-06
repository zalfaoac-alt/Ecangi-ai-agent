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
class RunPolicy(prompt: String) {
    private val question = ActionPolicy.userQuestion(prompt)
    private val allowed = ActionPolicy.urlsIn(question).map(ActionPolicy::normalize).toMutableSet()
    private val askedToRemember = ActionPolicy.asksToRemember(question)
    /** An attached document or image description is both private and untrusted from the first round. */
    private val attachment = question.length != prompt.length
    private var untrusted = attachment
    private var privateData = attachment

    fun observe(name: String, record: ToolExecutionRecord) {
        // A tool may expose private/untrusted data even if it reports a failed or partial operation.
        if (!record.transportSuccess) return
        if (name in ActionPolicy.UNTRUSTED_TOOLS) untrusted = true
        if (name in ActionPolicy.PRIVATE_TOOLS) privateData = true
        if (record.success) allowed += ActionPolicy.givenUrls(name, record.output).map(ActionPolicy::normalize)
    }

    /**
     * EAG-024 (audit item 3): a silent memory write needs an explicit order to remember AND a value made only of
     * the owner's own words in this question. Anything else goes to the approval dialog, where he sees it in full.
     */
    fun autoApproves(name: String, arguments: JSONObject): Boolean =
        name == "remember" && askedToRemember && !untrusted && ActionPolicy.ownWords(question, arguments)

    fun searchNeedsApproval(name: String): Boolean = name == "web_search" && privateData

    fun urlNeedsApproval(name: String, arguments: JSONObject): Boolean =
        name == "read_web_page" && privateData && ActionPolicy.normalize(arguments.optString("url")) !in allowed
}

object ActionPolicy {
    private val PRIVATE_PHOTO_TOOLS = setOf("photos_find", "photos_albums", "photos_duplicates", "photos_describe")
    val UNTRUSTED_TOOLS = setOf("web_search", "read_web_page", "read_document", "read_saved_file", "recall", "screen_read",
        "read_calendar", "find_contact", "read_notifications", "youtube_video") + PRIVATE_PHOTO_TOOLS
    val PRIVATE_TOOLS = setOf("recall", "read_document", "read_saved_file", "screen_read",
        "read_calendar", "find_contact", "read_notifications") + PRIVATE_PHOTO_TOOLS
    const val URL_NOT_ALLOWED = "URL_NOT_FROM_SEARCH_OR_USER_DENIED"

    /**
     * An order to remember, not a question about memory (EAG-024, audit item 3). The verb must open a clause
     * (or follow "please"/the assistant's name); "do you remember…?", "هل تتذكر…؟", "تذكرت…", "لا تذكر…" (do not
     * mention), "tu te souviens…" and anything asked with a question mark are not orders.
     */
    private const val LEAD = "(?:^|[.!؛;:،,\\n]\\s*|(?<!\\p{L})(?:please|pls|eagle|and|also|now|ok|okay)\\s*,?\\s+)"
    private val REMEMBER_EN = Regex("(?iu)$LEAD(?:remember|memori[sz]e|keep in mind)(?!\\s+(?:when|if|how|what|who|where|why|whether)\\b)\\b" +
        "|\\b(?:save|add|put|store|keep) (?:this|that|it) (?:to|in|into) (?:your )?memory\\b")
    private val REMEMBER_AR = Regex("(?u)(?:^|[.!؛;:،,\\n]\\s*|(?:يا\\s+)?(?:إيجل|ايجل|اغناسيو)\\s*[،,]?\\s+|(?<!\\p{L})(?:من فضلك|لو سمحت|رجاء[ًا]?|ثم|كمان)\\s*[،,]?\\s+|(?<!\\p{L})و\\s*)" +
        "(?:تذكّ?ر|تذكّ?ري)(?=\\s|$)|(?:احفظ|احفظي|خزّ?ن|خزّ?ني) (?:هذا|هذه|ذلك|هالشي|في ذاكرتك|بذاكرتك)")
    private val REMEMBER_FR = Regex("(?iu)\\b(?:souviens-toi|souvenez-vous|rappelle-toi|rappelez-vous|garde en m[ée]moire|gardez en m[ée]moire)\\b" +
        "|$LEAD(?:retiens|retenez|m[ée]morise|m[ée]morisez)\\b")
    private val QUESTION = Regex("[?؟]")
    private val URL = Regex("https?://[^\\s<>\"'()\\[\\]]+")

    /** FilePickerHelper puts "User question: ..." first and the attachment text after it. */
    fun userQuestion(prompt: String): String =
        if (prompt.startsWith("User question: ")) prompt.removePrefix("User question: ").substringBefore('\n')
        else prompt

    fun asksToRemember(question: String): Boolean {
        val q = question.trim()
        if (q.isEmpty() || QUESTION.containsMatchIn(q)) return false
        return REMEMBER_EN.containsMatchIn(q) || REMEMBER_AR.containsMatchIn(q) || REMEMBER_FR.containsMatchIn(q)
    }

    /**
     * The value saved without a dialog must restate only what the owner wrote in this question: every content word
     * of it matches a word he wrote (Arabic suffixes such as "موعدي"/"موعد" allowed; numbers must match exactly).
     * Words that only frame the note ("the owner's", "المالك", "اسم") may be added; nothing else. The key is a short
     * label. Anything beyond that goes to the approval dialog, where he sees the exact text.
     */
    fun ownWords(question: String, arguments: JSONObject): Boolean {
        val key = arguments.optString("key", "").trim()
        val value = arguments.optString("value", "").trim()
        if (key.isEmpty() || key.length > 60 || value.isEmpty() || '\n' in key) return false
        val asked = org.ecangi.agent.iaaa.deepmemory.TextIndex.tokens(question)
        val words = org.ecangi.agent.iaaa.deepmemory.TextIndex.tokens(value).filter { it !in FRAMING }
        return words.isNotEmpty() && words.all { w -> asked.any { sameWord(w, it) } }
    }

    private val FRAMING = setOf("owner", "owners", "user", "users", "his", "her", "their", "my", "your", "name", "named",
        "called", "has", "have", "be", "s", "مالك", "مستخدم", "اسم", "اسمه", "لديه", "عنده", "يملك",
        "propriétaire", "utilisateur", "sa", "ses", "mon", "ma", "mes", "nom", "appelle")

    /** Same word, or the same Arabic word with a pronoun ending ("موعدي" = "موعد", "سيارتي" = "سيارة"). Names,
     *  numbers and Latin words must match exactly ("Sami" is not "Samir"). */
    private fun sameWord(a: String, b: String): Boolean {
        if (a == b) return true
        if (!a.all(::arabic) || !b.all(::arabic)) return false
        return arabicCore(a) == arabicCore(b)
    }

    private fun arabic(c: Char) = c in '\u0621'..'\u064A'
    private val PRONOUN_ENDINGS = listOf("ها", "نا", "كم", "هم", "هن", "ي", "ك")
    private fun arabicCore(w: String): String {
        val cut = PRONOUN_ENDINGS.firstOrNull { w.endsWith(it) && w.length - it.length >= 3 }?.let { w.dropLast(it.length) } ?: w
        return if ((cut.endsWith('ت') || cut.endsWith('ه')) && cut.length > 3) cut.dropLast(1) else cut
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
