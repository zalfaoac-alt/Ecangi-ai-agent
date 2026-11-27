package org.ecangi.agent.iaaa.cognitive

/**
 * Arabizi: Lebanese (and other) Arabic written in Latin letters with numbers for Arabic sounds
 * ("kifak, shu 3am ta3mel? fta7li l whatsapp"). Recognised so Eagle answers the same way, and turned into
 * Arabic letters for the voice (an Arabic voice cannot read "3am" or "7abibi"). Pure, on the phone.
 */
object Arabizi {
    private val WORDS = setOf(
        "shu", "chou", "shou", "kifak", "kifik", "kifkon", "keefak", "ana", "enta", "inta", "ente", "inte", "huwwe", "hiyye", "na7na",
        "bade", "badde", "baddi", "badi", "bedde", "baddak", "badak", "baddik", "mesh", "msh", "mish", "ktir", "kteer", "hala2", "halla2",
        "3am", "yalla", "yala", "ma3", "kif", "kif", "wen", "wein", "ba3d", "ba3den", "la2", "akid", "akeed", "hayda", "haida", "hayde", "haydi",
        "mni7", "mnih", "tayeb", "tayyib", "sa7", "sah", "lesh", "leh", "ma", "fi", "fiye", "fik", "3a", "3al", "3ala", "iza", "eza", "law",
        "ya3ne", "ya3ni", "bas", "kamen", "kaman", "hon", "honik", "lyom", "bukra", "bokra", "mbere7", "khalas", "khalass", "ma3leh", "ma3lesh",
        "habibi", "7abibi", "7abibe", "ahla", "marhaba", "sho", "mafi", "ma fi", "3anjad", "ra7", "re7", "rou7", "ta3a", "t3a", "jib", "3tine",
        "fta7", "efta7", "sakker", "3mol", "e3mol", "a3mel", "7ot", "ktob", "ekteb", "nazzem", "rateb", "ba3at", "eb3at", "wa2ef")
    private val LATIN_WORD = Regex("[A-Za-z0-9']+")

    /** "3am", "fta7", "hala2": letters with a number standing for an Arabic sound. */
    private val TECH = Regex("(?i)^(?:mp[34]|h26[45]|x26[45]|[2-5]d|[2-8]k|[2-6]g|covid19|win\\d+)$")
    private fun numbered(w: String) = w.any { it.isLetter() } && w.any { it in "2356789" } &&
        w.none { it.isUpperCase() } && !TECH.matches(w)   // "5G", "MP3", "4K" are not Arabizi

    /** Does [text] look like Arabizi (Latin letters, Arabic words)? */
    fun detect(text: String): Boolean {
        if (text.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.ARABIC }) return false
        val words = LATIN_WORD.findAll(text.lowercase()).map { it.value }.toList()
        if (words.isEmpty()) return false
        val known = words.count { it in WORDS }
        val numbered = LATIN_WORD.findAll(text).map { it.value }.count(::numbered)
        return known >= 2 || (numbered >= 1 && known >= 1) || numbered >= 2 || (numbered >= 1 && words.size <= 6) ||
            (words.size <= 3 && known >= 1 && words.all { it in WORDS })
    }

    private val PAIRS = listOf("sh" to "ش", "ch" to "ش", "kh" to "خ", "gh" to "غ", "th" to "ث", "dh" to "ذ", "ou" to "و", "oo" to "و",
        "ee" to "ي", "aa" to "ا", "ai" to "ي", "ay" to "ي")
    private val ONE = mapOf('2' to "أ", '3' to "ع", '5' to "خ", '6' to "ط", '7' to "ح", '8' to "غ", '9' to "ق",
        'b' to "ب", 't' to "ت", 'j' to "ج", 'd' to "د", 'r' to "ر", 'z' to "ز", 's' to "س", 'f' to "ف", 'q' to "ق", 'k' to "ك",
        'l' to "ل", 'm' to "م", 'n' to "ن", 'h' to "ه", 'w' to "و", 'y' to "ي", 'g' to "ج", 'p' to "ب", 'v' to "ف", 'c' to "ك", 'x' to "كس",
        'i' to "ي", 'o' to "و", 'u' to "و")

    /** One Arabizi word in Arabic letters, close enough for a voice to say it ("kifak" → كيفك, "3am" → عم). */
    fun word(w: String): String {
        val s = w.lowercase()
        if (s.isEmpty() || s.all { it.isDigit() }) return w
        val out = StringBuilder(); var i = 0
        while (i < s.length) {
            val pair = if (i + 1 < s.length) PAIRS.firstOrNull { s.startsWith(it.first, i) } else null
            if (pair != null) { out.append(pair.second); i += 2; continue }
            val c = s[i]
            when {
                c == 'a' -> if (i == 0 || i == s.length - 1) out.append("ا")        // only at the ends: "ana" → انا, "kifak" → كيفك
                c == 'e' -> if (i == s.length - 1) out.append("ي") else if (i == 0) out.append("ا")   // "bade" → بدي
                i > 0 && c == s[i - 1] && c.isLetter() -> Unit                         // "nazzem" → نظم-like, no double letters
                else -> ONE[c]?.let(out::append) ?: out.append(c)
            }
            i++
        }
        return out.toString()
    }

    /** A whole Arabizi text in Arabic letters for the voice; English words in it stay as they are. */
    fun toArabic(text: String): String {
        val all = detect(text)   // a whole Arabizi answer: every word; otherwise only the clearly Arabizi ones
        return LATIN_WORD.replace(text) { m -> val w = m.value
            if (all && w.any { it.isLetter() } || w.lowercase() in WORDS || numbered(w)) word(w) else w }
    }
}
