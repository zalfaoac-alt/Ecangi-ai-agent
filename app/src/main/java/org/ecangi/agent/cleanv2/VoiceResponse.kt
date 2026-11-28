package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Builds speech from the verified, displayed answer. Spoken text never goes back into tools or chat history. */
internal class VoiceResponse private constructor(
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

        internal fun needsQualification(status: AnswerSourceFlow.Status) = status != AnswerSourceFlow.Status.SUPPORTED

        fun qualification(reply: ChatTurn.Reply, language: VoiceSettings.Language): String? {
            val unchecked = reply.message.unverifiedLabel != null ||
                reply.cited?.segments?.any { it.status == CitedAnswerVerifier.Status.UNVERIFIED } == true ||
                reply.lines?.any { needsQualification(it.status) } == true
            if (!unchecked) return null
            return when (language) {
                VoiceSettings.Language.LEBANESE -> "في معلومات بهالجواب بعد ما تأكّدنا منها."
                VoiceSettings.Language.ARABIC -> "بعض المعلومات في هذا الجواب غير متحقَّق منها."
                VoiceSettings.Language.ENGLISH -> "Some information in this answer could not be verified."
                VoiceSettings.Language.FRENCH -> "Certaines informations de cette réponse n’ont pas pu être vérifiées."
            }
        }

        fun prepare(written: String, language: VoiceSettings.Language, full: Boolean,
                    qualification: String? = null, contradiction: String? = null, approvalUncertain: Boolean = false): VoiceResponse {
            val label = when (language) {
                VoiceSettings.Language.ENGLISH -> "Details are on screen."
                VoiceSettings.Language.FRENCH -> "Les détails sont à l’écran."
                VoiceSettings.Language.ARABIC -> "التفاصيل معروضة على الشاشة."
                VoiceSettings.Language.LEBANESE -> "التفاصيل موجودة عالشاشة."
            }
            if (approvalUncertain) {
                val notice = when (language) {
                    VoiceSettings.Language.ENGLISH -> "I could not verify the required approval. Check the conversation before taking action."
                    VoiceSettings.Language.FRENCH -> "Je n’ai pas pu vérifier l’autorisation requise. Vérifiez la conversation avant d’agir."
                    VoiceSettings.Language.ARABIC -> "تعذّر التحقّق من الموافقة المطلوبة. راجع المحادثة قبل اتخاذ أي إجراء."
                    VoiceSettings.Language.LEBANESE -> "ما قدرت اتأكّد من الموافقة المطلوبة. راجع المحادثة قبل أي إجراء."
                }
                return VoiceResponse(written, notice, language, emptyList(), true)
            }
            if (qualification != null && contradiction == null)
                return VoiceResponse(written, "$qualification $label", language, emptyList(), true)
            val facts = contradiction ?: written
            val body = linkedLabel.replace(facts) { it.groupValues[1] }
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
            val speak = listOfNotNull(qualification, plain, label.takeIf { omitted || contradiction != null })
                .filter(String::isNotBlank).joinToString("\n")
            return VoiceResponse(written, speak, language, value.findAll(speak).map { it.value }.toList(), omitted || contradiction != null)
        }
    }
}
