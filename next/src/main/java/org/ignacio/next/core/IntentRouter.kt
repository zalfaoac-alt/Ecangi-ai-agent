package org.ignacio.next.core

import java.util.Locale

/**
 * Small deterministic pre-model firewall. The owner explicitly controls whether
 * a command is read-only or a device action; an LLM never chooses these routes.
 */
sealed interface OwnerIntent {
    data class OpenApplication(val requestedName: String) : OwnerIntent
    data object InspectScreen : OwnerIntent
    data class TapVisible(val label: String) : OwnerIntent
    data class TypeVisible(val value: String) : OwnerIntent
    data object ScrollVisible : OwnerIntent
    data class Conversation(val research: Boolean, val deep: Boolean) : OwnerIntent
}

object IntentRouter {
    private val ArabicMarks = Regex("[\\u064B-\\u065F\\u0670\\u0640]")
    private val whitespace = Regex("\\s+")
    private val open = Regex(
        "^(?:افتح|إفتح|أفتح|شغّل|شغل|ادخل إلى|ادخل على|open|launch|start)\\s+" +
            "(?:(?:تطبيق|برنامج|app|application)\\s+)?(.+)$", RegexOption.IGNORE_CASE)
    private val inspect = Regex(
        "^(?:(?:اقرأ|افحص|اعرض)\\s+(?:الشاشة|الواجهة)|read\\s+(?:the\\s+)?screen|" +
            "inspect\\s+(?:the\\s+)?screen)\\s*[.!؟?]*$", RegexOption.IGNORE_CASE)
    private val tap = Regex(
        "^(?:اضغط\\s+(?:على\\s+)?|انقر\\s+(?:على\\s+)?|click\\s+(?:on\\s+)?|" +
            "tap\\s+(?:on\\s+)?)(.+)$", RegexOption.IGNORE_CASE)
    private val type = Regex(
        "^(?:اكتب\\s+في\\s+الحقل\\s*:|اكتب\\s*:|type\\s*:|enter\\s*:)(.+)$",
        RegexOption.IGNORE_CASE)
    private val scroll = Regex(
        "^(?:مرر\\s+(?:للأسفل|إلى الأسفل)|انزل\\s+لأسفل|scroll\\s+down)\\s*$",
        RegexOption.IGNORE_CASE)
    private val noSearch = Regex(
        "دون\\s+(?:أي\\s+)?بحث|بدون\\s+(?:أي\\s+)?بحث|" +
            "لا\\s+(?:تستخدم|تستعمل|تجري|تقم\\s+ب)(?:\\s+أي)?\\s+(?:أداة\\s+)?بحث|" +
            "no\\s+(?:web\\s+)?search|without\\s+(?:using\\s+)?(?:the\\s+)?(?:internet|web|search)",
        RegexOption.IGNORE_CASE)
    private val positiveResearch = Regex(
        "ابحث|قم\\s+ببحث|تحقّق\\s+من\\s+المصادر|تحقق\\s+من\\s+المصادر|دراسة\\s+السوق|" +
            "research|search\\s+(?:the\\s+)?web|browse\\s+(?:the\\s+)?internet|" +
            "investigate\\s+online|verify\\s+sources",
        RegexOption.IGNORE_CASE)
    private val deepIntent = Regex(
        "عميق|بعمق|تفصيلي|استراتيجي|حلل|حلّل|دراسة\\s+جدوى|deep|thorough|strategic|" +
            "complex\\s+analysis|analy[sz]e\\s+in\\s+depth",
        RegexOption.IGNORE_CASE)

    fun classify(message: String): OwnerIntent {
        val raw = message.trim().replace(ArabicMarks, "").replace(whitespace, " ")
        if (raw.isBlank()) return OwnerIntent.Conversation(research = false, deep = false)
        inspect.matchEntire(raw)?.let { return OwnerIntent.InspectScreen }
        scroll.matchEntire(raw)?.let { return OwnerIntent.ScrollVisible }
        type.matchEntire(raw)?.let {
            return OwnerIntent.TypeVisible(it.groupValues[1].trim().take(2000))
        }
        tap.matchEntire(raw)?.let {
            return OwnerIntent.TapVisible(it.groupValues[1].trim().take(160))
        }
        open.matchEntire(raw)?.let {
            val name = it.groupValues[1].trim().trimEnd('!', '؟', '?', '.')
            // "open [a file]" is not necessarily an Android app.
            if (name.isNotBlank() && !name.startsWith("ملف") && !name.startsWith("file ", true)) {
                return OwnerIntent.OpenApplication(name.take(90))
            }
        }
        val research = positiveResearch.containsMatchIn(raw) &&
            !noSearch.containsMatchIn(raw)
        return OwnerIntent.Conversation(research = research, deep = deepIntent.containsMatchIn(raw))
    }

    fun responseLanguage(text: String): String {
        val ar = text.count { it in '\u0600'..'\u06FF' }
        val latin = text.count { it in 'a'..'z' || it in 'A'..'Z' }
        return if (ar > latin / 2 && ar > 0) "ar" else "en"
    }

    fun normalizeAppName(text: String): String = text
        .lowercase(Locale.ROOT).replace(ArabicMarks, "")
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
}
