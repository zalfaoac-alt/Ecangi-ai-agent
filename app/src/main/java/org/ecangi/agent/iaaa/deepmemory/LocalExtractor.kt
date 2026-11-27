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
        Rule(r("(?<!\\p{L})(?:ساكن|ساكنة|عايش|عايشة|أسكن|اسكن|بسكن|أعيش|اعيش|بعيش|منسكن)\\s+(?:في|فى|ب|بـ|ع|على|بال)\\s*$V"), "residence", P) { v, _ -> "يسكن في $v" },
        Rule(r("\\bi live in\\s+$V"), "residence", P) { v, _ -> "Lives in $v" },
        Rule(r("\\bj'habite (?:à|a|en|au|aux)\\s+$V"), "residence", P) { v, _ -> "Habite à $v" },
        Rule(r("(?<!\\p{L})(?:بشتغل|أشتغل|اشتغل|أعمل|اعمل|بعمل)\\s+(?:في|ب|بـ|ك|كـ|مع|عند|لدى)\\s*$V"), "work", P) { v, _ -> "يعمل: $v" },
        Rule(r("\\bi work (?:at|for|in|as)\\s+$V"), "work", P) { v, _ -> "Works: $v" },
        Rule(r("\\bje travaille (?:chez|à|a|dans|comme|en tant que|pour)\\s+$V"), "work", P) { v, _ -> "Travaille : $v" },
        Rule(r("(?<!\\p{L})(?:أنا|انا)\\s+((?:مهندس|محاسب|طبيب|دكتور|أستاذ|استاذ|مدير|سائق|شوفير|محامي|ممرض|مبرمج|موظف|معلم|تاجر)\\p{L}*(?:\\s+\\p{L}+)?)"), "job", P) { v, _ -> "المهنة: $v" },
        Rule(r("\\bi(?:'m| am) an? ((?:engineer|accountant|doctor|teacher|manager|driver|lawyer|nurse|developer|programmer|logistics|warehouse)\\w*(?:\\s+\\w+)?)"), "job", P) { v, _ -> "Job: $v" },
        Rule(r("\\bje suis ((?:ingénieur|comptable|médecin|professeur|directeur|chauffeur|avocat|infirmier|développeur)\\w*(?:\\s+\\w+)?)"), "job", P) { v, _ -> "Métier : $v" },
        Rule(r("(?<!\\p{L})(زوجتي|مرتي|زوجي|جوزي|ابني|إبني|بنتي|ابنتي|أخي|اخي|خيي|أختي|اختي|إختي|أمي|امي|إمي|أبي|ابي|بيي)\\s+(?:اسمه|اسمها|إسمه|إسمها)\\s+$N"), "family", F) { v, rel -> "$rel: $v" },
        Rule(r("\\bmy (wife|husband|son|daughter|brother|sister|mother|father)(?:'s name)? is\\s+$N"), "family", F) { v, rel -> "$rel: $v" },
        Rule(r("\\b(ma femme|mon mari|mon fils|ma fille|mon frère|ma sœur|ma mère|mon père) s'appelle\\s+$N"), "family", F) { v, rel -> "$rel : $v" },
        Rule(r("(?<!\\p{L})(?:ما بحب|ما بحبّ|لا أحب|لا احب|ما بطيق|بكره|أكره|اكره)\\s+$V"), null, F) { v, _ -> "لا يحب $v" },
        Rule(r("(?<!\\p{L}|ما )(?:بحب|أحب|احب|بموت ب|بموت على)\\s+$V"), null, F) { v, _ -> "يحب $v" },
        Rule(r("\\bi (?:don't|do not) like\\s+$V|\\bi hate\\s+$V"), null, F) { v, _ -> "Dislikes $v" },
        Rule(r("\\bi (?:really )?(?:like|love|enjoy|prefer)\\s+$V"), null, F) { v, _ -> "Likes $v" },
        Rule(r("\\bje n'aime pas\\s+$V|\\bje déteste\\s+$V"), null, F) { v, _ -> "N'aime pas $v" },
        Rule(r("\\bj'(?:aime|adore)\\s+$V|\\bje préfère\\s+$V"), null, F) { v, _ -> "Aime $v" }
    )

    /** Pure: the facts in one message of the owner. */
    fun extract(message: String): List<Item> {
        val text = message.trim()
        if (text.isEmpty() || SecretFilter.isSecret(text)) return emptyList()
        REMEMBER.find(text)?.let { m -> return listOf(Item(null, m.groupValues[1].trim().trimEnd('.', '!'), F)) }
        if (QUESTION.containsMatchIn(text) || NOT_ABOUT_HIM.containsMatchIn(text)) return emptyList()
        val out = mutableListOf<Item>()
        RULES.forEach { rule ->
            rule.regex.findAll(text).forEach { m ->
                val before = text.substring(maxOf(0, m.range.first - 12), m.range.first)
                if (HYPOTHETICAL.containsMatchIn(before)) return@forEach
                val groups = m.groupValues.drop(1).filter { it.isNotBlank() }
                val value = groups.last().trim().trimEnd('.', '!', ' ')
                val rel = if (groups.size > 1) groups.first().trim() else ""
                if (value.length < 2) return@forEach
                val slot = rule.slot?.let { if (it == "family") "family:" + rel.lowercase() else it }
                out += Item(slot, rule.text(value, rel), rule.kind)
            }
        }
        return out.distinctBy { it.slot ?: it.text }
    }
}
