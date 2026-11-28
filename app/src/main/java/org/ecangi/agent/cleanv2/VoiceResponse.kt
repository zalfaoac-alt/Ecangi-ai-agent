package org.ecangi.agent.cleanv2

import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Builds speech from the verified, displayed answer. Spoken text never goes back into tools or chat history. */
internal data class VoiceResponse(
    val written: String,
    val spoken: String,
    val language: VoiceSettings.Language,
    val protectedValues: List<String>,
    val omittedVisuals: Boolean
) {
    class Preference(val language: VoiceSettings.Language, val answer: VoiceSettings.Answer) :
        AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<Preference>

        fun attach(system: JSONArray): JSONArray {
            val register = when (language) {
                VoiceSettings.Language.LEBANESE -> "When answering in Arabic, use gentle, natural Beirut Lebanese for conversational explanations."
                VoiceSettings.Language.ARABIC -> "When answering in Arabic, use Modern Standard Arabic."
                VoiceSettings.Language.ENGLISH -> "Prefer English unless the owner requests another language."
                VoiceSettings.Language.FRENCH -> "Prefer French unless the owner requests another language."
            }
            val brevity = if (answer == VoiceSettings.Answer.SHORT)
                "Lead with a concise conversational explanation, keeping the full authoritative answer and all qualifications." else
                "Use a conversational register with full detail."
            return system.put(JSONObject().put("role", "system").put("content",
                "This is a live voice turn. $register Follow explicit language requests. $brevity " +
                    "Keep names, numbers, dates, uncertainty, warnings, and approval, execution and verification distinctions exact. " +
                    "Preserve the required answer format, citations, evidence and tool authorization."))
        }
    }

    companion object {
        private val marks = Regex("\\[(?:S?\\d+(?:[,،]\\s*S?\\d+)*)]")
        private val linkedLabel = Regex("\\[([^]\\n]+)]\\(https?://[^)\\n]+\\)")
        private val visual = Regex("(?s)```.*?(?:```|\\z)|(?im)\\b(?:https?://|www\\.)[^\\s)>]+|\\b[a-f0-9]{32,64}\\b")
        private val value = Regex("[\\p{Sc}]?[+−-]?\\p{N}+(?:[.,٫٬:/-]\\p{N}+)*[%٪]?")
        private val codeSymbols = Regex("[{};=<>]")
        private val decoration = Regex("(?m)^\\s{0,3}(?:#{1,6}|[>]|[-*+]) +|\\*\\*|__|^[\\s|:\\-]+$")
        private val spaces = Regex("[ \\t]{2,}")

        fun prepare(written: String, language: VoiceSettings.Language, full: Boolean): VoiceResponse {
            val label = when (language) {
                VoiceSettings.Language.ENGLISH -> "Details are on screen."
                VoiceSettings.Language.FRENCH -> "Les détails sont à l’écran."
                VoiceSettings.Language.ARABIC -> "التفاصيل معروضة على الشاشة."
                VoiceSettings.Language.LEBANESE -> "التفاصيل موجودة عالشاشة."
            }
            val body = linkedLabel.replace(written) { it.groupValues[1] }
            val omitted = !full && visual.containsMatchIn(body)
            val plain = (if (full) body else visual.replace(body, " "))
                .replace(marks, "")
                .replace(decoration, "")
                .replace(Regex("`([^`\\n]+)`")) { piece ->
                    val code = piece.groupValues[1]
                    if (!full && codeSymbols.containsMatchIn(code) &&
                        !value.containsMatchIn(code)) " " else code
                }
                .replace('|', '،')
                .replace(spaces, " ").trim()
            val speak = if (omitted) listOf(plain, label).filter(String::isNotBlank).joinToString("\n") else plain
            return VoiceResponse(written, speak, language, value.findAll(plain).map { it.value }.toList(), omitted)
        }
    }
}
