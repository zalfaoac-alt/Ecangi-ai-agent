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
    enum class Register { MSA, LEBANESE, ARABIZI, ENGLISH, FRENCH }
    data class Format(val table: Boolean = false, val list: Boolean = false, val steps: Boolean = false,
                      val maxLines: Int? = null, val maxSentences: Int? = null, val maxWords: Int? = null,
                      val short: Boolean = false, val detailed: Boolean = false) {
        val any get() = table || list || steps || maxLines != null || maxSentences != null || maxWords != null || short || detailed
    }
    /** said = what he says now; stored = what he confirmed before (same slot, different value). */
    data class Contradiction(val said: String, val stored: String, val alternatives: List<String> = emptyList(),
                             /** The disagreement involves a record whose subject is only inferred (uncertain). */
                             val possible: Boolean = false,
                             /** Values that may also be about this subject (inferred), beside a confirmed disagreement. */
                             val possibleAlternatives: List<String> = emptyList())
    data class Brief(val register: Register, val format: Format, val contradictions: List<Contradiction>, val refersBack: Boolean,
                     /** C3-AUD-06: memory could not be (fully) read; his words were not checked against it. */
                     val memoryUnchecked: org.ecangi.agent.iaaa.deepmemory.KnowledgeAuthority.Outcome? = null)

    private fun r(p: String) = Regex("(?i)$p")
    private const val B = "(?<!\\p{L})"; private const val E = "(?!\\p{L})"
    private val LEBANESE = r("$B(?:شو|هيدا|هيدي|هيك|بدي|بدك|بدو|هلق|هلّق|هلأ|منيح|إنو|انو|ليش|كيفك|فيي|مش|كتير|شي|قديش|وين|لكان|يلا|عطيني|الشي|منشان|مشان|كمان|هون|هونيك|بعرف|ما بعرف|تبع|تبعي)$E")
    private val FRENCH = setOf("le", "la", "les", "des", "est", "une", "du", "et", "pour", "que", "dans", "je", "tu", "vous", "moi", "mon", "ma", "quel", "quelle", "comment", "pourquoi", "fais", "donne", "en", "un", "deux", "avec", "sur", "pas", "réponds", "explique", "phrase", "phrases", "est-ce", "qu", "c")

    private val TABLE = r("(?:بجدول|ب جدول|(?:في|على شكل|كـ?|ضمن|حط(?:ها|هن|لي)? ب|اعمل(?:لي)?|اعملي|أعدّ|اعد|سو(?:ّ)?ي(?:لي)?)\\s*جدول|\\b(?:in|as|into) a table\\b(?! (?:tennis|of contents))|\\btable format\\b|\\b(?:make|build|create|give me) a table\\b(?! (?:tennis|of contents))|\\ben tableau\\b|\\bsous forme de tableau\\b|\\bfais(?:-moi)? un tableau\\b)")
    private val LIST = r("(?:على شكل (?:نقاط|بنود|قائمة|لائحة)|بنقاط|بالنقاط|ب(?:بنود|قائمة|لائحة)|نقاط مختصرة|\\b(?:bullet(?:s| points)?|as a list|in a list|list them)\\b|\\b(?:en points|sous forme de liste|en liste)\\b)")
    private val LIST_N = r("$FRAME$NUM\\s*(?:نقاط|نقط|بنود|(?:bullet )?points)$E")
    private val STEPS = r("(?:خطوة (?:ب|بـ)?خطوة|خطوة خطوة|بالخطوات|على شكل خطوات|شو الخطوات|\\bstep[- ]by[- ]step\\b|\\bin steps\\b|\\bwhat are the steps\\b|${B}étape par étape$E|${B}les étapes$E)")
    private val SHORT = r("(?:باختصار|بإختصار|مختصر|بإيجاز|باقتضاب|بكلمتين|بالمختصر|\\bbriefly\\b|\\bshort answer\\b|\\bkeep it short\\b|\\bin short\\b|\\btl;?dr\\b|\\ben bref\\b|${B}brièvement$E|\\bcourt\\b)")
    private val DETAILED = r("(?:بالتفصيل|بالتفاصيل|بشكل مفصل|بشكل مفصّل|مفصّل|مفصل|بإسهاب|\\bin detail\\b|\\bdetailed\\b|\\bthorough(?:ly)?\\b|${B}en détail$E|${B}détaillé(?:e)?$E)")
    private const val NUM = "(\\d+|[٠-٩]+|واحد|واحدة|اثنين|اتنين|ثلاث|تلات|ثلاثة|تلاتة|أربع|اربع|أربعة|اربعة|خمس|خمسة|ست|ستة|سبع|سبعة|عشر|عشرة|one|two|three|four|five|six|seven|ten|une|un|deux|trois|quatre|cinq|six|sept|dix)"
    /** A limit only when framed as one ("in 3 lines", "بسطرين", "en une phrase"); "give me 5 words in French" is content. */
    private const val FRAME = "(?:(?<!\\p{L})(?:ب|في|على|بـ)\\s*|(?<!\\p{L})(?:in|en|within|under|at most|no more than|less than|max(?:imum)?|maximum)\\s+)"
    private val LINES = r("$FRAME$NUM\\s*(?:أسطر|اسطر|سطور|سطر|lines?|lignes?)$E|$B(?:بسطر|بسطر واحد|في سطر واحد|بسطرين)$E")
    private val SENTENCES = r("$FRAME$NUM\\s*(?:جمل|جملة|جملات|sentences?|phrases?)$E|$B(?:بجملة|بجملة واحدة|بجملتين)$E")
    private val WORDS = r("$FRAME$NUM\\s*(?:كلمة|كلمات|words?|mots?)$E")
    private val BACK = r("$B(?:نفس الشي|نفس الشيء|متل قبل|مثل قبل|متل ما قلت|مثل ما قلت|كمّل|كمل|أكمل|اكمل|المرة الماضية|يلي قلتلي|الذي قلته)$E|\\b(?:the same|as before|continue|the previous one|the last one|same thing)\\b|$B(?:le même|comme avant|continue|pareil)$E")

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
        if (Arabizi.detect(question)) return Register.ARABIZI
        val words = Regex("\\p{L}+").findAll(question.lowercase(java.util.Locale.ROOT)).map { it.value }.toList()
        val fr = words.filter { it in FRENCH }.distinct().size   // two French words at least: "la la land", "des moines" stay English
        return if (fr >= 2 && fr > words.size / 6 || question.any { it in "éèêàçùâîôû" } && fr >= 1) Register.FRENCH else Register.ENGLISH
    }

    fun format(question: String): Format = Format(
        table = TABLE.containsMatchIn(question), list = LIST.containsMatchIn(question) || LIST_N.containsMatchIn(question), steps = STEPS.containsMatchIn(question),
        maxLines = count(LINES.find(question), TWO), maxSentences = count(SENTENCES.find(question), TWO),
        maxWords = WORDS.find(question)?.groupValues?.getOrNull(1)?.let(::number),
        short = SHORT.containsMatchIn(question), detailed = DETAILED.containsMatchIn(question))

    /** What he says now about a slot (where he lives, his work…) that differs from the value he confirmed. */
    /**
     * C3-AUD-06: checked against what KnowledgeAuthority says is confirmed for that subject now (never simply the first
     * matching record): when the confirmed records disagree, all of them are named and none is chosen.
     */
    fun contradictions(question: String, confirmed: List<FactStore.Fact>): List<Contradiction> {
        val authority = org.ecangi.agent.iaaa.deepmemory.KnowledgeAuthority
        val known = confirmed as? org.ecangi.agent.iaaa.deepmemory.DeepMemory.Confirmed
        // Memory not (fully) read: nothing it may still hold in a cache is used to judge his words.
        if (known != null && known.outcome != org.ecangi.agent.iaaa.deepmemory.KnowledgeAuthority.Outcome.FOUND) return emptyList()
        val res = known?.resolution ?: authority.resolve(confirmed)
        return LocalExtractor.extract(question).mapNotNull { item ->
            val slot = item.slot ?: return@mapNotNull null
            // The same subject rule as KnowledgeAuthority: an explicit slot, or a subject inferred from a slotless record.
            val standing = res.current.filter { it.status == FactStore.Status.CONFIRMED && !it.trashed && !it.sensitive &&
                authority.subject(it)?.first == slot }
            if (standing.isEmpty()) return@mapNotNull null
            val disputed = standing.filter { it.id in res.conflictIds }
            if (disputed.size > 1) {
                // A confirmed disagreement stays confirmed; inferred records that may belong to it are named beside it.
                val definite = disputed.filter { it.id !in res.possible }
                val maybe = disputed.filter { it.id in res.possible }
                return@mapNotNull if (definite.size > 1) Contradiction(item.text, definite.first().text, definite.drop(1).map { it.text },
                    possible = false, possibleAlternatives = maybe.map { it.text })
                else Contradiction(item.text, disputed.first().text, disputed.drop(1).map { it.text }, possible = true)
            }
            // No dispute: the record that stands for the subject (an explicit slot before an inferred one).
            val top = standing.firstOrNull { it.slot == slot } ?: standing.first()
            if (same(top.text, item.text)) null else Contradiction(item.text, top.text)
        }
    }

    /** Same value, or one contains the other ("بيروت" / "بيروت هلق"); different scripts are not compared. */
    private fun same(a: String, b: String): Boolean {
        val arabic = { t: String -> t.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.ARABIC } }
        if (arabic(a) != arabic(b)) return true
        val x = TextIndex.normalize(a).split(Regex("\\s+")).filter { it.isNotBlank() }.toSet()
        val y = TextIndex.normalize(b).split(Regex("\\s+")).filter { it.isNotBlank() }.toSet()
        return x == y || x.containsAll(y) || y.containsAll(x)
    }

    fun of(question: String, confirmed: List<FactStore.Fact> = emptyList()) =
        Brief(register(question), format(question), contradictions(question, confirmed), BACK.containsMatchIn(question),
            (confirmed as? org.ecangi.agent.iaaa.deepmemory.DeepMemory.Confirmed)?.outcome
                ?.takeIf { it != org.ecangi.agent.iaaa.deepmemory.KnowledgeAuthority.Outcome.FOUND })

    fun render(b: Brief): String = buildString {
        appendLine("TURN BRIEF (worked out on the phone from the owner's own words; follow it):")
        appendLine("- Answer in " + when (b.register) {
            Register.LEBANESE -> "Lebanese Arabic, as he wrote"; Register.MSA -> "Modern Standard Arabic, as he wrote"
            Register.ARABIZI -> "Arabizi (Lebanese Arabic in Latin letters with numbers: 2=ء 3=ع 5=خ 7=ح), exactly as he wrote"
            Register.ENGLISH -> "English"; Register.FRENCH -> "French" } + " unless he asked for another language in this message.")
        val f = b.format
        if (f.any) appendLine("- Shape he asked for: " + listOfNotNull(
            "a Markdown pipe table".takeIf { f.table }, "a bullet list".takeIf { f.list }, "numbered steps".takeIf { f.steps },
            f.maxLines?.let { "at most $it line(s)" }, f.maxSentences?.let { "at most $it sentence(s)" }, f.maxWords?.let { "about $it words at most" },
            "short".takeIf { f.short }, "detailed".takeIf { f.detailed }).joinToString(", ") + ". This overrides the default style.")
        if (b.refersBack) appendLine("- His message points back to the conversation (this/that/the same/continue): resolve it from the earlier turns, do not guess a new subject.")
        b.contradictions.forEach {
            if (it.alternatives.isNotEmpty()) appendLine("- He now says \"${it.said}\", and his memory holds confirmed values that " +
                (if (it.possible) "may be about the same subject and may disagree: " else "disagree: ") +
                "\"" + (listOf(it.stored) + it.alternatives).joinToString("\" / \"") + "\"" +
                (if (it.possibleAlternatives.isEmpty()) "" else ", and possibly also \"" + it.possibleAlternatives.joinToString("\" / \"") +
                    "\" (may be about the same subject)") + ". Do not choose one yourself; if it matters for this answer, ask him which is right.")
            else appendLine("- He now says \"${it.said}\" but earlier confirmed \"${it.stored}\". Memory takes his new words as a correction " +
                "(the old value stays in its history). If it matters for this answer, mention the change in one short sentence; " +
                "if it looks like a slip, ask which is right.")
        }
        b.memoryUnchecked?.let { o ->
            appendLine("- His memory could not be read for this check (${o.name}): do not say his words agree or disagree with what " +
                "he confirmed before, and do not treat it as having no confirmed facts.")
        }
    }.trim()

    /** Adds the brief as a system message (after the main prompt and memory). */
    fun attach(question: String, confirmed: List<FactStore.Fact>, system: JSONArray): JSONArray =
        system.put(JSONObject().put("role", "system").put("content", render(of(question, confirmed))))
}
