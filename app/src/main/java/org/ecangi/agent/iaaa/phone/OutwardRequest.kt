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
    private val clauseSplit = Regex("[\n;؛]+")
    private val draftOnly = Regex(
        """(?iu)\b(?:draft[- ]only|only (?:a )?draft|just (?:a )?draft|keep (?:it )?as (?:a )?draft|seulement (?:un )?brouillon|brouillon uniquement)\b|""" +
            """(?:مسودة فقط|المسودة فقط|بس (?:المسودة|فرجيني النص))|\b(?:maswade bas|bas l maswade)\b"""
    )

    enum class Decision { REQUEST, DENY, CONFLICT }

    fun decision(tool: String, ownerText: String): Decision {
        val verb = when (tool) { "compose_message" -> SEND; "dial" -> CALL; "photos_share" -> SHARE; else -> return Decision.DENY }
        val lowered = marks.replace(ownerText.lowercase(Locale.ROOT), "").replace('أ', 'ا')
            .replace('إ', 'ا').replace('آ', 'ا').replace('’', '\'').replace("é", "e")
        val text = quotes.replace(lowered, " ").trim()
        val request = Regex("^$LEAD(?:$verb)(?=\\s+\\S)") // imperative and a nonempty object
        val prohibition = Regex(
            """(?iu)(?<!\p{L})(?:(?:do not|don't|never|no)\s+(?:actually\s+)?(?:$verb)(?!\p{L})|""" +
                """(?:ne\s+|n')(?:\p{L}[' ]\s*)?(?:$verb)(?!\p{L})\s+(?:pas|jamais)|""" +
                """و?(?:لا|ما|مش|بلا|لن|لم)\s+(?:ت?(?:$verb)|ت(?:بعت|بعث|رسل|رسلها|بعتها|تصل|شارك)\p{L}*)(?!\p{L})|""" +
                """(?:ma|la|mish|bala)\s+(?:t?eb3at\w*|t?b3at\w*|t?et(?:ti|te)sel\w*|t?share\w*|(?:$verb))(?!\p{L}))"""
        )
        val positive = request.containsMatchIn(clauseSplit.split(text, limit = 2).first())
        val prohibited = prohibition.containsMatchIn(text)
        if (positive && prohibited) return Decision.CONFLICT
        if (!positive || prohibited || draftOnly.containsMatchIn(text)) return Decision.DENY
        // The first word alone is not a complete recipient/content when phrased as a bare deictic.
        if (tool == "compose_message" && text.matches(Regex("""^$LEAD(?:$verb)\s+(?:it|this|that|this message|هذا|هيدا|ce message)[.!؟?]*$""")))
            return Decision.DENY
        return Decision.REQUEST
    }
}
