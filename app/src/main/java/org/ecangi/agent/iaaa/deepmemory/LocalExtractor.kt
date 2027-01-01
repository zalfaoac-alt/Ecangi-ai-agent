package org.ecangi.agent.iaaa.deepmemory

/**
 * Finds what the owner says about himself with fixed rules that run on the phone (no model, no network):
 * name, where he lives, where and as what he works, family names, likes and dislikes, and anything he
 * explicitly asks to remember — in Arabic (Standard and Lebanese), English and French. Questions and
 * hypotheticals ("لو…", "if…", "si…") are skipped; secrets never pass (SecretFilter).
 * A slot (name, residence, work, job, family:…) holds one current value: a new value is his correction.
 */
object LocalExtractor {
    data class Item(val slot: String?, val text: String, val kind: FactStore.Kind)

    private const val V = "([^،,.؛;!؟?\\n]{2,60})"   // a value: up to the end of the clause
    private const val N = "(\\p{L}+(?:\\s+(?!و)\\p{L}+)?)"  // a name: one or two words (not "و…" = "and …")
    private val HYPOTHETICAL = Regex("(?i)(?<!\\p{L})(?:لو|إذا|اذا|افرض|تخيل|if|suppose|imagine|si)(?!\\p{L})")
    private val QUESTION = Regex("[؟?]\\s*$")
    /** Text he asks to translate, correct or rewrite is not about him. */
    private val NOT_ABOUT_HIM = Regex("(?i)^\\s*(?:ترجم|ترجملي|صحح|صحّح|لخص|لخّص|اعد صياغة|أعد صياغة|translate|correct|rewrite|summari[sz]e|traduis|corrige|résume)|[\"«]")

    private data class Rule(val regex: Regex, val slot: String?, val kind: FactStore.Kind, val text: (String, String) -> String)
    private fun r(p: String) = Regex("(?i)$p")
    private val P = FactStore.Kind.PROFILE
    private val F = FactStore.Kind.FACT

    private val REMEMBER = r("^\\s*(?:تذك[ّ]?ر|احفظ|إحفظ|خل[ّ]?ي ببالك|remember|note|souviens-toi|rappelle-toi|retiens)\\s+(?:إنو|انو|إنه|انه|أن|ان|إن|that|que|qu')?\\s*(.{3,200})")
    private val RULES = listOf(
        Rule(r("(?:اسمي|إسمي)\\s+(?:هو\\s+)?$N"), "name", P) { v, _ -> "الاسم: $v" },
        Rule(r("\\bmy name is\\s+$N"), "name", P) { v, _ -> "Name: $v" },
        Rule(r("\\bje m'appelle\\s+$N"), "name", P) { v, _ -> "Nom : $v" },
        Rule(r("(?<!\\p{L})(?:ساكن|ساكنة|عايش|عايشة|أسكن|اسكن|بسكن|أعيش|اعيش|بعيش|منسكن)\\s+(?:(?:في|فى|ع|على|بـ)\\s+|ب(?=\\p{L}{3}))$V"), "residence", P) { v, _ -> "يسكن في $v" },
        Rule(r("\\bi live in\\s+$V"), "residence", P) { v, _ -> "Lives in $v" },
        Rule(r("\\bj'habite (?:à|a|en|au|aux)\\s+$V"), "residence", P) { v, _ -> "Habite à $v" },
        Rule(r("(?<!\\p{L})(?:بشتغل|أشتغل|أعمل)\\s+(?:(?:في|ك|كـ|مع|عند|لدى|بـ)\\s+|ب(?=\\p{L}{3})|ك(?=\\p{L}{3}))$V"), "work", P) { v, _ -> "يعمل: $v" },
        Rule(r("\\bi work (?:at|for|as)\\s+$V"), "work", P) { v, _ -> "Works: $v" },
        Rule(r("\\bje travaille (?:chez|à|a|dans|comme|en tant que|pour)\\s+$V"), "work", P) { v, _ -> "Travaille : $v" },
        Rule(r("(?<!\\p{L})(?:أنا|انا)\\s+((?:مهندس|محاسب|طبيب|دكتور|أستاذ|استاذ|مدير|سائق|شوفير|محامي|ممرض|مبرمج|موظف|معلم|تاجر)\\p{L}*(?:\\s+(?!و)\\p{L}+)?)"), "job", P) { v, _ -> "المهنة: $v" },
        Rule(r("\\bi(?:'m| am) an? ((?:engineer|accountant|doctor|teacher|manager|driver|lawyer|nurse|developer|programmer|logistics|warehouse)\\w*(?:\\s+\\w+)?)"), "job", P) { v, _ -> "Job: $v" },
        Rule(r("\\bje suis ((?:ingénieur|comptable|médecin|professeur|directeur|chauffeur|avocat|infirmier|développeur)\\w*(?:\\s+\\w+)?)"), "job", P) { v, _ -> "Métier : $v" },
        Rule(r("(?<!\\p{L})(زوجتي|مرتي|زوجي|جوزي|ابني|إبني|بنتي|ابنتي|أخي|اخي|خيي|أختي|اختي|إختي|أمي|امي|إمي|أبي|ابي|بيي)\\s+(?:اسمه|اسمها|إسمه|إسمها)\\s+$N"), "family", F) { v, rel -> "$rel: $v" },
        Rule(r("\\bmy (wife|husband|son|daughter|brother|sister|mother|father)(?:'s name is| is called| is named)\\s+$N"), "family", F) { v, rel -> "$rel: $v" },
        Rule(r("\\b(ma femme|mon mari|mon fils|ma fille|mon frère|ma sœur|ma mère|mon père) s'appelle\\s+$N"), "family", F) { v, rel -> "$rel : $v" },
        Rule(r("(?<!\\p{L})(?:ما بحب|ما بحبّ|لا أحب|لا احب|ما بطيق|أكره|اكره)\\s+$V"), null, F) { v, _ -> "لا يحب $v" },
        Rule(r("(?<!\\p{L}|ما )(?:بحب|أحب|احب|بموت ب|بموت على)\\s+$V"), null, F) { v, _ -> "يحب $v" },
        Rule(r("\\bi (?:don't|do not) like\\s+$V|\\bi hate\\s+$V"), null, F) { v, _ -> "Dislikes $v" },
        Rule(r("\\bi (?:really )?(?:like|love|enjoy|prefer)\\s+$V"), null, F) { v, _ -> "Likes $v" },
        Rule(r("\\bje n'aime pas\\s+$V|\\bje déteste\\s+$V"), null, F) { v, _ -> "N'aime pas $v" },
        Rule(r("\\bj'(?:aime|adore)\\s+$V|\\bje préfère\\s+$V"), null, F) { v, _ -> "Aime $v" }
    )

    /** Commands about the app or a task, not facts about him ("غيّر اسمي بالتطبيق…", "اعمل بحث…"). */
    private val COMMAND_START = Regex("(?i)^\\s*(?:(?:يا\\s+)?(?:إيجل|ايجل|نسر|eagle)[\\s،,]*)?(?:غي[ّ]?ر|بد[ّ]?ل|عد[ّ]?ل|صح[ّ]?ح|اعمل|إعمل|ابحث|دور|دوّر|شوف|افتح|ابعت|" +
        "change|rename|search|find|open|send|make|change|cherche|ouvre|envoie)(?!\\p{L})")
    /** Allowed before a first-person verb in its clause: "أنا", "و", "هلق", "currently"…; anything else is someone else's subject. */
    private val OWN_SUBJECT = Regex("(?i)^(?:\\s|أنا|انا|و|بس|هلق|هلّق|حالياً|حاليا|من زمان|اليوم|i|and|now|currently|je|et|maintenant|actuellement|yes|إيه|ايه)*$")
    /** "بحب اعرف…" = "I'd like to know…", not a taste. */
    private val VERB_NEXT = Regex("^(?:[اأإ](?!ل)\\p{L}{2,}|to\\s)")
    private val NAME_STOP = Regex("^(?:بال|لل|في|على|عن|من|to|the|in|is)", RegexOption.IGNORE_CASE)

    /**
     * The text of an order to remember ("remember …", at the start of his message), or null. Such an order is saved
     * as a
     * note by the memory tool, which asks first unless the exact payload is his own words (ActionPolicy).
     */
    fun rememberOrder(message: String): String? =
        REMEMBER.find(message.trim())?.groupValues?.get(1)?.trim()?.trimEnd('.', '!')

    /**
     * Pure: the facts in one message of the owner. [rememberOrders] false (automatic learning): an order to remember is
     * not learned here; a saved note, if the owner approved it, becomes a fact through the note migration only
     * (C4-AUD-07).
     */
    fun extract(message: String, rememberOrders: Boolean = true): List<Item> {
        val text = message.trim()
        if (text.isEmpty() || SecretFilter.isSecret(text)) return emptyList()
        // C4-AUD-07: questions, quoted or task words are checked BEFORE any remember order is read from them.
        if (QUESTION.containsMatchIn(text) || NOT_ABOUT_HIM.containsMatchIn(text) || COMMAND_START.containsMatchIn(text)) return emptyList()
        if (rememberOrders) rememberOrder(text)?.let { return listOf(Item(null, it, F)) }
        val out = mutableListOf<Item>()
        RULES.forEach { rule ->
            rule.regex.findAll(text).forEach { m ->
                val before = text.substring(maxOf(0, m.range.first - 12), m.range.first)
                if (HYPOTHETICAL.containsMatchIn(before)) return@forEach
                // Someone else's sentence ("خيي ساكن بفرنسا"): only "أنا/و/هلق…" may come before the verb in its
                // clause.
                val clause = text.substring(0, m.range.first).split(Regex("[،,.؛;!؟?\\n]")).last()
                if (rule.slot != "family" && !OWN_SUBJECT.matches(clause)) return@forEach
                val groups = m.groupValues.drop(1).filter { it.isNotBlank() }
                val value = groups.last().trim().trimEnd('.', '!', ' ')
                val rel = if (groups.size > 1) groups.first().trim() else ""
                if (value.length < 2) return@forEach
                if (rule.slot == null && VERB_NEXT.containsMatchIn(value)) return@forEach
                if ((rule.slot == "name" || rule.slot == "family") && NAME_STOP.containsMatchIn(value)) return@forEach
                val slot = rule.slot?.let { if (it == "family") "family:" + rel.lowercase() else it }
                out += Item(slot, rule.text(value, rel), rule.kind)
            }
        }
        return out.distinctBy { it.slot ?: it.text }
    }
}
