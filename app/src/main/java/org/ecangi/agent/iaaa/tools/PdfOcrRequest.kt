package org.ecangi.agent.iaaa.tools

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** An outbound OCR call must come from the owner's request for this exact file. */
internal object PdfOcrRequest {
    private val ArabicMarks = Regex("[\u064B-\u065F\u0670]")
    private val read = Regex(
        "^(?:(?:please|(?:can|could|would) you|peux-tu|pouvez-vous|stp|من فضلك|لو سمحت|ممكن|fik|fina)\\s+)*" +
            "(?:read|summari[sz]e|extract (?:the )?text (?:from|in)|transcribe|ocr|what(?:'s| is) (?:written |printed )?in|" +
            "lis|lire|résumer?|transcris|transcrire|(?:extrais|extraire) (?:le )?texte (?:du|de)|que dit|" +
            "اقر[اأ]|اقرالي|قرا(?:لي)?|خبرني شو مكتوب ب|لخص(?:لي)?|استخرج (?:لي )?النص من|شو مكتوب ب?|ماذا كتب في|" +
            "[ei]?2ra(?:li)?|lakh[hk]e[sṣ](?:le|li)?|shu maktoub b?)" +
            "(?:[- ]moi)?(?:\\s+|(?=هال(?:ملف|مستند)))",
        RegexOption.IGNORE_CASE
    )
    private val negative = Regex(
        "(?iu)(?:^|\\s)(?:don'?t|do not|never|no|not|ne|pas|jamais|لا|ما|مش|بلاش|بدون|ma|mish|bala)(?=\\s|$)"
    )
    private val filePrefix = Regex(
        "^(?:(?:me|the|file|pdf|named|called|le|la|fichier|document|nommé|intitulé|الملف|المستند|ملف|اسمه|lmalaf|malaf)\\s+)*",
        RegexOption.IGNORE_CASE
    )
    private val attachment = Regex(
        "^(?:this (?:pdf|file|attachment)|the attached (?:pdf|file|document)|it|" +
            "ce (?:pdf|fichier|document)|la pièce jointe|le fichier joint|" +
            "هال(?:ملف|مستند)|هيدا الملف|(?:هذا|هذه) (?:الملف|الوثيقة|المستند)|الملف المرفق|" +
            "hal ?(?:pdf|file|malaf)|hayda l?malaf)(?=$|[\\s.?!؟،,:;])",
        RegexOption.IGNORE_CASE
    )

    fun allows(words: String?, filename: String, selectedAttachment: String?): Boolean {
        val original = words?.trim().orEmpty()
        val text = normalize(original)
        if (negative.containsMatchIn(text)) return false
        val request = read.find(text) ?: return false
        val subject = text.substring(request.range.last + 1)
        // The command is normalized. Recover the original position to compare the exact filename.
        val prefixLength = filePrefix.find(subject)?.value?.length ?: 0
        val nameStart = request.range.last + 1 + prefixLength
        val rawStart = original.indices.asSequence().filter { original[it] !in '\u064B'..'\u065F' && original[it] != '\u0670' }
            .elementAtOrNull(nameStart)
        val named = rawStart?.let { original.substring(it).trimStart('"', '\'', '«', '“') }.orEmpty()
        if (named.startsWith(filename) && boundary(named.drop(filename.length))) return true
        return selectedAttachment == filename && attachment.containsMatchIn(subject) &&
            !OTHER_PDF.containsMatchIn(subject)
    }

    private fun normalize(words: String) = words.replace(ArabicMarks, "").replace("إ", "ا").replace("أ", "ا")
    private val OTHER_PDF = Regex("(?i)\\.pdf\\b")
    private fun boundary(rest: String) = rest.isEmpty() || rest.first() in " \t\r\n?!؟،,:;\"'»”" ||
        rest.startsWith('.') && (rest.length == 1 || rest[1].isWhitespace())

    internal data class Observation(val text: String, val truncated: Boolean)

    private val startPage = Regex(
        """(?iu)(?:\b(?:from|starting at|starting from)\s+page\s+|من\s+(?:الصفحة|صفحة)\s+|(?:[àa] partir de|depuis)\s+la page\s+)([0-9٠-٩]{1,7})(?![0-9٠-٩])"""
    )

    fun requestedStartPage(words: String?, filename: String, selectedAttachment: String?): Int? {
        if (!allows(words, filename, selectedAttachment)) return null
        val pages = startPage.findAll(words.orEmpty()).mapNotNull {
            it.groupValues[1].map { ch -> Character.digit(ch, 10) }.joinToString("").toIntOrNull()?.takeIf { n -> n > 0 }
        }.distinct().take(2).toList()
        return pages.singleOrNull()
    }

    /** The attachment and any later tool calls in a turn share a cap and cached observations. */
    class Budget : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<Budget> {
            const val MAX_PAGES = 10
            const val MAX_CHARS = 16_000
        }

        private val lock = Mutex()
        private val observations = mutableMapOf<Pair<String, Int>, Observation>()
        private var attempts = 0

        suspend fun read(path: String, page: Int, fetch: suspend () -> String): Observation? = lock.withLock {
            val ref = path to page
            observations[ref]?.let { return@withLock it }
            if (attempts >= MAX_PAGES) return@withLock null
            attempts++
            val raw = fetch()
            Observation(takeCompleteUtf16(raw, MAX_CHARS), raw.length > MAX_CHARS).also { observations[ref] = it }
        }
    }
}

/** Never end a clipped document/OCR sample in the middle of a Unicode surrogate pair. */
internal fun takeCompleteUtf16(value: String, limit: Int): String {
    var end = minOf(value.length, limit)
    if (end in 1 until value.length && Character.isHighSurrogate(value[end - 1]) &&
        Character.isLowSurrogate(value[end])) end--
    return value.substring(0, end)
}
