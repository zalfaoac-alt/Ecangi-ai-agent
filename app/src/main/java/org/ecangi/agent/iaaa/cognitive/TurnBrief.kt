package org.ecangi.agent.iaaa.cognitive

import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.ecangi.agent.iaaa.deepmemory.LocalExtractor
import org.ecangi.agent.iaaa.deepmemory.TextIndex
import org.json.JSONArray
import org.json.JSONObject

/**
 * Part 2 §1 (intent understanding): before the model answers, the phone works out from the owner's own words
 * what he expects — the language and dialect to answer in, the shape he asked for (table, list, steps, a number
 * of lines, sentences or words, short or detailed) and anything he now says that differs from what he confirmed
 * earlier. Fixed rules, no network; the result is a short note the model follows and AnswerQuality checks.
 */
object TurnBrief {
    enum class Register { MSA, LEBANESE, ENGLISH, FRENCH }
    data class Format(val table: Boolean = false, val list: Boolean = false, val steps: Boolean = false,
                      val maxLines: Int? = null, val maxSentences: Int? = null, val maxWords: Int? = null,
                      val short: Boolean = false, val detailed: Boolean = false) {
        val any get() = table || list || steps || maxLines != null || maxSentences != null || maxWords != null || short || detailed
    }
    /** said = what he says now; stored = what he confirmed before (same slot, different value). */
    data class Contradiction(val said: String, val stored: String)
    data class Brief(val register: Register, val format: Format, val contradictions: List<Contradiction>, val refersBack: Boolean)

    private fun r(p: String) = Regex("(?i)$p")
    private const val B = "(?<!\\p{L})"; private const val E = "(?!\\p{L})"
    private val LEBANESE = r("$B(?:شو|هيدا|هيدي|هيك|بدي|بدك|بدو|هلق|هلّق|هلأ|عم|منيح|إنو|انو|ليش|كيفك|فيك|فيي|مش|كتير|شي|قديش|وين|لكان|يلا|خلص|عطيني|قلي|قلّي|الشي|منشان|مشان|كمان|هون|هونيك|بعرف|ما بعرف|تبع|تبعي)$E")
    private val FRENCH = setOf("le", "la", "les", "des", "est", "une", "du", "et", "pour", "que", "dans", "je", "tu", "vous", "moi", "mon", "ma", "quel", "quelle", "comment", "pourquoi", "fais", "donne")

    private val TABLE = r("(?:بجدول|ب جدول|(?:في|على شكل|كـ?|ضمن|حط(?:ها|هن|لي)? ب|اعمل(?:لي)?|اعملي|أعدّ|اعد|سو(?:ّ)?ي(?:لي)?)\\s*جدول|\\b(?:in|as|into) a table\\b|\\btable format\\b|\\b(?:make|build|create|give me) a table\\b|\\btabular\\b|\\ben tableau\\b|\\bsous forme de tableau\\b|\\bfais(?:-moi)? un tableau\\b)")
    private val LIST = r("(?:على شكل (?:نقاط|بنود|قائمة|لائحة)|بنقاط|بالنقاط|ب(?:بنود|قائمة|لائحة)|نقاط مختصرة|\\b(?:bullet(?:s| points)?|as a list|in a list|list them)\\b|\\b(?:en points|sous forme de liste|en liste)\\b)")
    private val LIST_N = r("$B(?:ب|في)?\\s*$NUM\\s*(?:نقاط|نقط|بنود|(?:bullet )?points)$E")
    private val STEPS = r("(?:خطوة (?:ب|بـ)?خطوة|خطوة خطوة|بالخطوات|على شكل خطوات|شو الخطوات|\\bstep[- ]by[- ]step\\b|\\bin steps\\b|\\bwhat are the steps\\b|\\bétape par étape\\b|\\bles étapes\\b)")
    private val SHORT = r("(?:باختصار|بإختصار|مختصر|بإيجاز|باقتضاب|بكلمتين|بالمختصر|\\bbriefly\\b|\\bshort answer\\b|\\bkeep it short\\b|\\bin short\\b|\\btl;?dr\\b|\\ben bref\\b|\\bbrièvement\\b|\\bcourt\\b)")
    private val DETAILED = r("(?:بالتفصيل|بالتفاصيل|بشكل مفصل|بشكل مفصّل|مفصّل|مفصل|بإسهاب|\\bin detail\\b|\\bdetailed\\b|\\bthorough(?:ly)?\\b|\\ben détail\\b|\\bdétaillé(?:e)?\\b)")
    private const val NUM = "(\\d+|[٠-٩]+|واحد|واحدة|اثنين|اتنين|ثلاث|تلات|ثلاثة|تلاتة|أربع|اربع|أربعة|اربعة|خمس|خمسة|ست|ستة|سبع|سبعة|عشر|عشرة|one|two|three|four|five|six|seven|ten|une|un|deux|trois|quatre|cinq|six|sept|dix)"
    private val LINES = r("$B(?:ب|في|على)?\\s*$NUM\\s*(?:أسطر|اسطر|سطور|سطر|lines?|lignes?)$E|\\bin (?:one|a single) line\\b|$B(?:بسطر|بسطر واحد|في سطر واحد)$E|$B(?:بسطرين|سطرين)$E|\\ben une ligne\\b")
    private val SENTENCES = r("$B(?:ب|في)?\\s*$NUM\\s*(?:جمل|جملة|جملات|sentences?|phrases?)$E|\\bin (?:one|a single) sentence\\b|$B(?:بجملة|بجملة واحدة|بجملتين|جملتين)$E|\\ben une phrase\\b")
    private val WORDS = r("$B(?:ب|في)?\\s*$NUM\\s*(?:كلمة|كلمات|words?|mots?)$E|\\b(?:under|max(?:imum)?|at most|less than) (\\d+) words\\b")
    private val BACK = r("$B(?:هيدا|هيدي|هذا|هذه|ذلك|نفسه|نفس الشي|نفس الشيء|متل قبل|مثل قبل|متل ما قلت|كمّل|كمل|أكمل|اكمل|الأخير|السابق)$E|\\b(?:it|that|this one|the same|as before|continue|the previous|the last one)\\b|\\b(?:ça|cela|le même|comme avant|continue)\\b")

    private fun number(token: String): Int? {
        val t = token.lowercase(java.util.Locale.ROOT)
        t.map { if (it in '٠'..'٩') '0' + (it - '٠') else it }.joinToString("").toIntOrNull()?.let { return it }
        return when (t) {
            "واحد", "واحدة", "one", "un", "une" -> 1; "اثنين", "اتنين", "two", "deux" -> 2
            "ثلاث", "تلات", "ثلاثة", "تلاتة", "three", "trois" -> 3; "أربع", "اربع", "أربعة", "اربعة", "four", "quatre" -> 4
            "خمس", "خمسة", "five", "cinq" -> 5; "ست", "ستة", "six" -> 6; "سبع", "سبعة", "seven", "sept" -> 7
            "عشر", "عشرة", "ten", "dix" -> 10; else -> null
        }
    }

    private fun count(m: MatchResult?, two: Regex): Int? {
        m ?: return null
        m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }?.let { return number(it) }
        return if (two.containsMatchIn(m.value)) 2 else 1
    }
    private val TWO = r("(?:ين|tw)")

    fun register(question: String): Register {
        if (question.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.ARABIC })
            return if (LEBANESE.containsMatchIn(question)) Register.LEBANESE else Register.MSA
        val words = Regex("\\p{L}+").findAll(question.lowercase(java.util.Locale.ROOT)).map { it.value }.toList()
        return if (words.count { it in FRENCH } > words.size / 6 && words.any { it in FRENCH }) Register.FRENCH else Register.ENGLISH
    }

    fun format(question: String): Format = Format(
        table = TABLE.containsMatchIn(question), list = LIST.containsMatchIn(question) || LIST_N.containsMatchIn(question), steps = STEPS.containsMatchIn(question),
        maxLines = count(LINES.find(question), TWO), maxSentences = count(SENTENCES.find(question), TWO),
        maxWords = WORDS.find(question)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.let(::number),
        short = SHORT.containsMatchIn(question), detailed = DETAILED.containsMatchIn(question))

    /** What he says now about a slot (where he lives, his work…) that differs from the value he confirmed. */
    fun contradictions(question: String, confirmed: List<FactStore.Fact>): List<Contradiction> =
        LocalExtractor.extract(question).mapNotNull { item ->
            val slot = item.slot ?: return@mapNotNull null
            val stored = confirmed.firstOrNull { it.slot == slot && it.status == FactStore.Status.CONFIRMED && !it.trashed && !it.sensitive }
                ?: return@mapNotNull null
            if (same(stored.text, item.text)) null else Contradiction(item.text, stored.text)
        }

    private fun same(a: String, b: String) = TextIndex.normalize(a).trim() == TextIndex.normalize(b).trim()

    fun of(question: String, confirmed: List<FactStore.Fact> = emptyList()) =
        Brief(register(question), format(question), contradictions(question, confirmed), BACK.containsMatchIn(question))

    fun render(b: Brief): String = buildString {
        appendLine("TURN BRIEF (worked out on the phone from the owner's own words; follow it):")
        appendLine("- Answer in " + when (b.register) {
            Register.LEBANESE -> "Lebanese Arabic, as he wrote"; Register.MSA -> "Modern Standard Arabic, as he wrote"
            Register.ENGLISH -> "English"; Register.FRENCH -> "French" } + " unless he asked for another language in this message.")
        val f = b.format
        if (f.any) appendLine("- Shape he asked for: " + listOfNotNull(
            "a Markdown pipe table".takeIf { f.table }, "a bullet list".takeIf { f.list }, "numbered steps".takeIf { f.steps },
            f.maxLines?.let { "at most $it line(s)" }, f.maxSentences?.let { "at most $it sentence(s)" }, f.maxWords?.let { "about $it words at most" },
            "short".takeIf { f.short }, "detailed".takeIf { f.detailed }).joinToString(", ") + ". This overrides the default style.")
        if (b.refersBack) appendLine("- His message points back to the conversation (this/that/the same/continue): resolve it from the earlier turns, do not guess a new subject.")
        b.contradictions.forEach {
            appendLine("- He now says \"${it.said}\" but earlier confirmed \"${it.stored}\". Do not silently pick one: if it matters for this answer, " +
                "say so in one short sentence and ask which is right. Memory is not changed until he confirms.")
        }
    }.trim()

    /** Adds the brief as a system message (after the main prompt and memory). */
    fun attach(question: String, confirmed: List<FactStore.Fact>, system: JSONArray): JSONArray =
        system.put(JSONObject().put("role", "system").put("content", render(of(question, confirmed))))
}
