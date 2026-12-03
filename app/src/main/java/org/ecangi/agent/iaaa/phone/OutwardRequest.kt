package org.ecangi.agent.iaaa.phone

import java.util.Locale

/** Owner text permits offering a confirmation, never dispatch. No generic follow-up can create that permission. */
internal object OutwardRequest {
    private val marks = Regex("[\u064B-\u065F\u0670]")
    private val quotes = Regex("""«[^»]*»|“[^”]*”|"[^"]*"|\x60[^\x60]*\x60""")
    private const val SEND = "send|text|message|whatsapp|email|e-mail|envoie|envoies|ارسل|ابعث|ابعت|راسل|eb3at|ba3at|b3at"
    private const val CALL = "call|ring|dial|appelle|telephone|اتصل|تلفن|تلفنلي|احكي مع|احكى مع|دق(?:لي)?|رن(?:لي)?|ettesel|ettisil|etisil|da22|de2"
    private const val SHARE = "share|send|partage|envoie|شارك|شاركلي|ارسل|ابعت|ابعث|eb3at|ba3at"
    private const val LEAD = "(?:(?:please|peux-tu|pouvez-vous|stp|من فضلك|لو سمحت|ممكن|fik|fina)\\s+)*"
    private val attributed = Regex("""(?iu)^(?:email|message|whatsapp)\s+(?:says|said|states|indicates|mentions|reads|from)\b""")
    private val clauseSplit = Regex("[\n;؛]+")
    private val draftOnly = Regex(
        """(?iu)\b(?:draft[- ]only|only (?:a )?draft|just (?:a )?draft|keep (?:it )?as (?:a )?draft|seulement (?:un )?brouillon|brouillon uniquement)\b|""" +
            """(?:مسودة فقط|المسودة فقط|بس (?:المسودة|فرجيني النص))|\b(?:maswade bas|bas l maswade)\b"""
    )

    private val deictic = Regex("""(?iu)^$LEAD(?:$SEND)\s+(?:it|this(?: message)?|that(?: message)?|the (?:same )?message|ce message|le meme message|هذا|هيدا|هذه الرسالة|هالرسالة|hal risale)(?!\p{L})""")

    fun missingMessage(ownerText: String): Boolean {
        val t = normalized(ownerText)
        return !t.contains(':') && !quotes.containsMatchIn(t) && deictic.containsMatchIn(t)
    }

    private fun normalized(ownerText: String) = marks.replace(ownerText.lowercase(Locale.ROOT), "").replace('أ', 'ا')
        .replace('إ', 'ا').replace('آ', 'ا').replace('’', '\'').replace("é", "e")

    enum class Decision { REQUEST, DENY, CONFLICT }

    fun decision(tool: String, ownerText: String): Decision {
        val verb = when (tool) { "compose_message" -> SEND; "dial" -> CALL; "photos_share" -> SHARE; else -> return Decision.DENY }
        val lowered = normalized(ownerText)
        val text = quotes.replace(lowered, " ").trim()
        val request = Regex("^$LEAD(?:$verb)(?=\\s+\\S)") // imperative and a nonempty object
        val prohibition = Regex(
            """(?iu)(?<!\p{L})(?:(?:do not|don't|never|no)\s+(?:actually\s+)?(?:$verb)(?!\p{L})|""" +
                """(?:ne\s+|n')(?:\p{L}[' ]\s*)?(?:$verb)(?!\p{L})\s+(?:pas|jamais)|""" +
                """و?(?:لا|ما|مش|بلا|لن|لم)\s+(?:ت?(?:$verb)|ت(?:بعت|بعث|رسل|رسلها|بعتها|تصل|شارك)\p{L}*)(?!\p{L})|""" +
                """(?:ma|la|mish|bala)\s+(?:t?eb3at\w*|t?b3at\w*|t?et(?:ti|te)sel\w*|t?share\w*|(?:$verb))(?!\p{L}))"""
        )
        val positive = !attributed.containsMatchIn(text) && request.containsMatchIn(clauseSplit.split(text, limit = 2).first())
        val prohibited = prohibition.containsMatchIn(text) || Regex(
            """(?iu)^$LEAD(?:$verb)\s+(?:rien|nothing|لا شيء|ولا شي)(?!\p{L})"""
        ).containsMatchIn(text)
        if (positive && prohibited) return Decision.CONFLICT
        if (!positive || prohibited || draftOnly.containsMatchIn(text)) return Decision.DENY
        if (tool == "compose_message" && missingMessage(ownerText)) return Decision.DENY
        return Decision.REQUEST
    }
}
