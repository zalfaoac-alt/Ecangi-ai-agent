package org.ecangi.agent.iaaa
import org.json.JSONObject
import org.ecangi.agent.iaaa.photos.PhotoClassificationPreview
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
    /** Distinctive words of the private material read in this request (owner's test, Dec 11 2026). */
    private val privateWords = HashSet<String>().also { if (attachment) it += ActionPolicy.distinctWords(prompt.replace(question, "")) }
    private val ownWords = ActionPolicy.distinctWords(question)
    /** Owner protocol: outside content (web, documents, other apps' screens, notifications) was read in this request. */
    private var outside = attachment
    private val observedPhotos = mutableSetOf<Long>()
    fun observe(name: String, record: ToolExecutionRecord) {
        // A tool may expose private/untrusted data even if it reports a failed or partial operation.
        if (!record.transportSuccess) return
        if (name == "photos_find" && record.success) observedPhotos += PhotoClassificationPreview.observedIds(record.output)
        if (name in ActionPolicy.UNTRUSTED_TOOLS || name in setOf("composio_search", "composio_connect", "composio_execute")) untrusted = true
        if (name in org.ecangi.agent.iaaa.governance.ApprovalPolicy.OUTSIDE_CONTENT_TOOLS) outside = true
        if (name in ActionPolicy.PRIVATE_TOOLS) { privateData = true; privateWords += ActionPolicy.distinctWords(record.output); searchApproved = false }   // new private material: ask again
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
     * [unattended] = a scheduled run with nobody watching: every lasting action asks, so it is refused there (audit
     * CLAUDE-AUD-01: the approval that used to stop core writes in such runs is kept for them).
     */
    fun gate(name: String, declaredApproval: Boolean, arguments: JSONObject = JSONObject(), unattended: Boolean = false): String? = when {
        name == "composio_search" && (untrusted || outside || privateData) -> "COMPOSIO_UNTRUSTED_CONTEXT"
        name == PhotoClassificationPreview.NAME && !PhotoClassificationPreview.allowedIds(arguments, observedPhotos) ->
            "PHOTO_IDS_NOT_OBSERVED_CALL_PHOTOS_FIND"
        name == "composio_search" && unattended -> "PERMISSION_DENIED"
        org.ecangi.agent.iaaa.governance.ApprovalPolicy.refused(name) -> org.ecangi.agent.iaaa.governance.ApprovalPolicy.FINANCIAL_DISABLED
        org.ecangi.agent.iaaa.governance.ApprovalPolicy.tierOf(name) != null ->
            if (org.ecangi.agent.iaaa.governance.ApprovalPolicy.asksFirst(name, outside || unattended)) ASK else null
        declaredApproval && !autoApproves(name, arguments) -> ASK   // an unclassified tool keeps its declared permission
        else -> null
    }
    companion object { const val ASK = "ASK_OWNER" }

    /**
     * A search after private material was read asks first only when the query carries words from that material that the
     * owner did not type himself; a general query («Lebanon generator price 2026») goes out without a card.
     * Without a query to inspect, it asks (the earlier, stricter rule).
     */
    /** Owner's phone, Dec 11 2026: after one «نفّذ», the next searches of the same request do not ask again. */
    var searchApproved = false

    fun searchNeedsApproval(name: String, arguments: JSONObject = JSONObject()): Boolean {
        if (name != "web_search" || !privateData || searchApproved) return false
        val query = arguments.optString("query").ifBlank { return true }
        return ActionPolicy.distinctWords(query).any { it in privateWords && it !in ownWords }
    }

    fun urlNeedsApproval(name: String, arguments: JSONObject): Boolean =
        name == "read_web_page" && privateData && ActionPolicy.normalize(arguments.optString("url")) !in allowed
}

object ActionPolicy {
    /** GPT audit: evidence of reading is a successful, non-empty page read, not any tool call. */
    fun readAPage(r: ToolExecutionRecord): Boolean = r.name == "read_web_page" && r.success &&
        runCatching { org.json.JSONObject(r.output) }.getOrNull()?.let { it.optBoolean("success", true) && it.optString("text").isNotBlank() } == true

    /** Pure: distinctive words (4+ letters or digits, lower case) used to tell private material from a general query. */
    fun distinctWords(text: String): Set<String> = Regex("[\\p{L}\\p{N}]{4,}").findAll(text.lowercase()).map { it.value }.toSet()

    private val GMAIL_TOOLS = setOf("gmail_list", "gmail_open")   // Mail is private and written by others.
    private val PRIVATE_FILE_TOOLS = setOf("photos_find", "photos_albums", "photos_duplicates", "photos_describe", "photos_classification_preview", "search_local_documents")
    val UNTRUSTED_TOOLS = setOf("web_search", "read_web_page", "read_document", "read_saved_file", "recall", "screen_read",
        "read_calendar", "find_contact", "read_notifications", "youtube_video") + PRIVATE_FILE_TOOLS + GMAIL_TOOLS
    val PRIVATE_TOOLS = setOf("recall", "read_document", "read_saved_file", "screen_read",
        "read_calendar", "find_contact", "read_notifications") + PRIVATE_FILE_TOOLS + GMAIL_TOOLS
    const val URL_NOT_ALLOWED = "URL_NOT_FROM_SEARCH_OR_USER_DENIED"

    private val REMEMBER = Regex(
        "(?iu)\\b(remember|memori[sz]e|keep in mind|save (this|that|it) (to|in) (your )?memory)\\b|" +
            "تذكّ?ر(?!ة)|احفظ (هذا|هذه|ذلك|في ذاكرتك)|خزّ?ن (هذا|هذه|ذلك|في ذاكرتك)|" +
            "souviens|rappelle-toi|retiens|m[ée]morise|garde en m[ée]moire")
    private val URL = Regex("https?://[^\\s<>\"'()\\[\\]]+")

    /** FilePickerHelper puts "User question: ..." first and the attachment text after it. */
    fun userQuestion(prompt: String): String =
        if (prompt.startsWith("User question: ")) prompt.removePrefix("User question: ").substringBefore('\n')
        else prompt

    /**
     * C4-AUD-01: an order to remember is the owner's own imperative: outside quotes, at the start of what he wrote
     * (after an optional "Eagle,"/"please"), and not a question. A quoted, negated ("don't remember"), hypothetical
     * ("if I said remember…"), descriptive ("he told me to remember…") or questioning use is not an order. The same
     * rule as Dot's D1 ActionPolicy.asksToRemember (e484e2d3), with the quote rule of PhoneIntents.unquotedOwnerWords
     * kept here until integration.
     */
    fun asksToRemember(question: String): Boolean {
        val words = unquoted(question)
        val imperative = REMEMBER.find(words) ?: return false
        return !words.trimEnd().endsWith("?") && !words.trimEnd().endsWith("؟") &&
            DIRECT_MEMORY_PREFIX.matches(words.substring(0, imperative.range.first))
    }

    private val DIRECT_MEMORY_PREFIX = Regex(
        """(?iu)\s*(?:(?:eagle|إيجل|ايجل)\s*[,،:]\s*|(?:please|من فضلك|لو سمحت|s['’]il (?:te|vous) plaît)\s+)*""")
    private val QUOTED_WORDS = Regex(
        """(?s)\x22(?:\\.|[^\x22\\])*(?:\x22|$)|«[^»]*(?:»|$)|“[^”]*(?:”|$)|‘[^’]*(?:’|$)|\x60[^\x60]*(?:\x60|$)|(?<![\p{L}\p{N}])'[^'\r\n]+'""")

    /** The owner's own words: anything he quotes (a forwarded message, someone else's words) is removed. */
    fun unquoted(text: String): String = QUOTED_WORDS.replace(text, " ")

    /**
     * C4-AUD-01: the exact memory payload restates what the owner said, nothing more and nothing turned around:
     * - every content word of the value is one he wrote outside quotes (Arabic pronoun endings allowed; names,
     *   numbers and Latin words exactly, single digits included), in the same order (a swapped relation
     *   "Ali is Sami's brother" for "Sami is Ali's brother" fails);
     * - every negation he wrote is kept in the value and none is added, each as its own token, so a negation that
     *   moves to another clause ("car is not blue" → "car is blue … not red") fails;
     * - the key is a short label made of his words or plain label words ("note", "ملاحظة"…).
     * Framing words ("the owner's", "المالك", "name") may be added. Anything else goes to the dialog.
     */
    fun ownPayload(question: String, arguments: JSONObject): Boolean {
        val key = arguments.optString("key", "").trim()
        val value = arguments.optString("value", "").trim()
        if (key.isEmpty() || key.length > 60 || value.isEmpty() || '\n' in key || arguments.length() > 2) return false
        if (value.any(::unspaced)) return unspacedPayload(question, key, value)
        // Only what the owner said after the remember order is compared; the order itself is not part of the payload.
        val text = unquoted(question)
        val asked = clauses(REMEMBER.find(text)?.let { text.substring(it.range.last + 1) } ?: text)
        val content = words(value).filter { it !in FRAMING && it !in CONJUNCTIONS }
        if (content.none { it != NOT }) return false
        val keyWords = words(key.replace('_', ' ').replace('-', ' '))
        // Every restated word must have been said, in order (a number, a name, a negation cannot move or change).
        var at = 0
        val touched = HashSet<Int>()
        for (w in content) {
            val i = (at until asked.size).firstOrNull { sameToken(w, asked[it].first) } ?: return false
            touched += asked[i].second
            at = i + 1
        }
        // C4 third audit: in each clause the payload draws on, every meaningful word he said is restated (in the key or
        // the value): an estimate, a sign or another person cannot be dropped; and its negations are exactly kept. Saving
        // one whole clause of several stays possible. Any doubt goes to the approval dialog.
        val said = asked.filter { it.second in touched }.map { it.first }
        val restated = content + keyWords
        if (said.any { it != NOT && it !in FRAMING && restated.none { r -> sameToken(r, it) } }) return false
        if (said.count { it == NOT } != content.count { it == NOT }) return false
        return keyWords.all { k -> k in FRAMING || k in LABELS || asked.any { sameWord(k, it.first) } }
    }

    /** Words with the index of the clause they belong to. Clauses end at punctuation followed by a space (so 9:30, 3.5
     *  and 1,000 stay whole) or at a coordinating conjunction. */
    private fun clauses(text: String): List<Pair<String, Int>> {
        val out = ArrayList<Pair<String, Int>>()
        var c = 0
        for (part in CLAUSE_BREAK.split(text)) {
            for (w in words(part)) if (w in CONJUNCTIONS) c++ else out += w to c
            c++
        }
        return out
    }

    private val CLAUSE_BREAK = Regex("[,;.!?؟،؛]+(?=\\s|$)")
    // Only conjunctions joining independent statements split clauses. A disjunction ("or", "أو", "ou", "oder"…) is an
    // alternative, not two facts: it stays a word of the clause, so "blue or green" is never saved as "blue".
    private val CONJUNCTIONS = setOf("and", "but", "و", "لكن", "بس", "et", "mais", "y", "pero", "und", "aber",
        "e", "ma", "и", "но", "ve", "ama", "और", "لیکن")

    private const val NOT = "¬"
    // Letters, combining marks (Devanagari, Persian and Arabic vowel signs) and numbers form one word.
    private val WORD = Regex("[\\p{L}\\p{M}\\p{N}]+")

    private val DIACRITICS = Regex("[ً-ْـ]")

    /** Lower-cased words of [text], Arabic spelling unified (ة→ه, أ/إ/آ→ا, ى→ي, diacritics and tatweel removed, "ال" dropped),
     *  every script's digits written as ASCII (٩ is 9), each negation word as the single token [NOT].
     *  Single characters and digits count. Unspaced scripts (Chinese, Japanese) form whole-run words: they can only match
     *  identically, so any difference falls back to explicit approval. */
    private fun words(text: String): List<String> =
        WORD.findAll(signed(text.lowercase().replace(DIACRITICS, "").map(::asciiDigit).joinToString("")))
            .map { m -> arabicSpelling(m.value).let { if (it in NEGATION_WORDS) NOT else it } }.toList()

    /** A sign written before a number is part of its value: -5 and +5 become the words "minus 5" and "plus 5", so a
     *  changed or dropped sign is a changed word. A hyphen between digits or letters (9-5, 2026-12-07) is not a sign. */
    private fun signed(text: String): String =
        SIGN.replace(text) { m -> if (m.value == "+") " plus " else " minus " }

    private val SIGN = Regex("(?<![\\p{L}\\p{N}])[-+\u2212](?=\\d)")

    private fun asciiDigit(c: Char): Char = if (Character.isDigit(c)) '0' + Character.digit(c, 10) else c

    /** Chinese, Japanese kana and Korean are written without spaces, so word matching cannot separate them. */
    private fun unspaced(c: Char) = c in '぀'..'ヿ' || c in '㐀'..'鿿' || c in '가'..'힯'

    /** Negation marks of unspaced scripts: 不 没 沒 非 未 无 無 别 勿, Japanese な and じゃ. */
    private const val UNSPACED_NEGATIONS = "不没沒非未无無别勿なじゃ"

    /** Unspaced text is compared as a whole: the owner's value must appear in his question, and so must its key, with the
     *  same number of negation marks on both sides. Any other difference goes to the approval dialog. */
    private fun unspacedPayload(question: String, key: String, value: String): Boolean {
        val q = compact(unquoted(question))
        val v = compact(value)
        val k = compact(key)
        if (v.isEmpty() || k.isEmpty() || !q.contains(v) || !q.contains(k)) return false
        return q.count { it in UNSPACED_NEGATIONS } == v.count { it in UNSPACED_NEGATIONS }
    }

    /** Lower-cased letters and digits only (no spaces or punctuation), digits as ASCII. */
    private fun compact(text: String): String =
        signed(text.lowercase().replace(DIACRITICS, "").map(::asciiDigit).joinToString("")).filter { it.isLetterOrDigit() }

    private fun arabicSpelling(w: String): String {
        if (!w.all(::arabic)) return w
        val s = w.replace('ة', 'ه').replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ى', 'ي')
        return if (s.startsWith("ال") && s.length >= 4) s.drop(2) else s
    }

    private fun sameToken(w: String, a: String): Boolean =
        if (w == NOT || a == NOT) w == a else sameWord(w, a)

    // Negation in the languages the owner may write in. A missed negation would let "is not blue" be saved as "is blue",
    // so the list is widened by language (English, French, Arabic and Lebanese Arabizi, Spanish, Portuguese, Italian,
    // German, Turkish, Russian, Hindi, Persian). Unspaced scripts are covered by the exact whole-run comparison instead.
    private val NEGATION_WORDS = setOf("not", "no", "never", "don", "doesn", "isn", "won", "can", "t", "لا", "لم", "لن", "ليس",
        "ليست", "مش", "مو", "ne", "pas", "jamais", "aucun", "nunca", "non", "não", "nao", "mai", "nicht", "kein", "keine",
        "nie", "değil", "yok", "не", "нет", "नहीं", "نیست", "نه", "mish", "msh", "mosh", "mush", "machi", "mesh")
    private val LABELS = setOf("note", "notes", "fact", "info", "detail", "reminder", "preference", "ملاحظة", "معلومة", "تذكير", "تفضيل",
        "rappel", "préférence")
    private val FRAMING = setOf("owner", "owners", "user", "users", "his", "her", "their", "my", "your", "name", "named",
        "called", "has", "have", "be", "is", "are", "s", "مالك", "مستخدم", "اسم", "اسمه", "لديه", "عنده", "يملك",
        "propriétaire", "utilisateur", "sa", "ses", "son", "mon", "ma", "mes", "nom", "appelle", "est",
        // Function words the owner may leave out or add ("that", "the", "I"…): they carry no value of their own.
        "the", "a", "an", "that", "this", "i", "it", "de", "du", "des", "le", "la", "les", "un", "une", "ce", "cette", "que",
        "ان", "dass", "che")

    /** Same word, or the same Arabic word with a pronoun ending ("موعدي" = "موعد"). Names, numbers and Latin words
     *  must match exactly ("Sami" is not "Samir", "15" is not "16"). */
    private fun sameWord(a: String, b: String): Boolean {
        if (a == b) return true
        if (!a.all(::arabic) || !b.all(::arabic)) return false
        return arabicCore(a) == arabicCore(b)
    }

    private fun arabic(c: Char) = c in 'ء'..'ي'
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
