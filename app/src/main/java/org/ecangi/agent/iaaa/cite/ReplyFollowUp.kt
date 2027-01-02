package org.ecangi.agent.iaaa.cite

import org.ecangi.agent.iaaa.AgentAnswer
import org.json.JSONArray
import org.json.JSONObject

/** Recognizes self-contained follow-ups, not instructions to verify claims against external sources. */
internal object ReplyFollowUp {
    private val arabicMarks = Regex("[\u064B-\u065F\u0670]")
    private fun normalized(text: String) = text.trim().lowercase(java.util.Locale.ROOT)
        .replace(arabicMarks, "").replace(Regex("\\s+"), " ")
        .trimEnd('?', '؟', '.', '!', ' ')

    private val provenanceAr = Regex("""(?:ما (?:مدى )?موثوقي[ةه]|شو (?:مدى )?موثوقي[ةه]) (?:الجواب|الرد)(?: (?:السابق|(?:الذي|اللي) (?:أعطيتني (?:إياه|اياه)|اعطيتني (?:إياه|اياه)|عطيتني (?:إياه|اياه|ياه))))?""")
    private val provenanceEn = Regex("""how reliable (?:was|is) (?:your|the) (?:previous|last) (?:answer|reply)""")
    private val provenanceFr = Regex("""(?:quelle est la fiabilité de (?:ta|votre) (?:dernière réponse|réponse précédente)|(?:ta|votre) (?:dernière réponse|réponse précédente) est-elle fiable)""")
    private val speakingStyle = Regex("""(?:هل تستطيع|هل يمكنك|فيك|ممكن) (?:أن )?(?:الجواب|الإجابة|الاجابة|تجاوب|تجاوبني|تجيب) (?:ب?اللهج[ةه] (?:اللبناني[ةه]|السوري[ةه]|المصري[ةه])|باللبناني)|can you (?:answer|reply|speak) in (?:lebanese|egyptian|syrian)(?: arabic)?|(?:peux-tu|pouvez-vous) (?:répondre|parler) en (?:libanais|arabe libanais)""")
    private val appointmentTime = Regex(
        """(?:عدل|غير) (?:لي )?(?:الموعد|موعدي) (?:خلي(?:ه)? يصير )?(?:عالساع[ةه]|عالساعة|على الساع[ةه]|إلى الساع[ةه]|الى الساع[ةه]|الساع[ةه]) [0-9٠-٩]{1,2}(?::[0-9٠-٩]{2})?(?: (?:صباحا|صباح|مساء|مساءا|المسا|الصبح|pm|am))?"""
    )

    private enum class Language { AR, EN, FR }

    private fun language(question: String): Language? = normalized(question).let {
        when {
            provenanceAr.matches(it) -> Language.AR
            provenanceEn.matches(it) -> Language.EN
            provenanceFr.matches(it) -> Language.FR
            else -> null
        }
    }

    fun isDirect(question: String): Boolean = language(question) != null ||
        normalized(question).let { speakingStyle.matches(it) || appointmentTime.matches(it) }

    private fun whole(cited: CitedAnswerVerifier.Citation?): Boolean =
        cited != null && !cited.sourceId.isNullOrBlank() && !cited.quote.isNullOrBlank()

    /** Reports what the saved automatic checker marked, never a truth score or fresh sources. */
    fun provenanceAnswer(question: String, verification: String?): AgentAnswer? {
        val language = language(question) ?: return null
        val report = VerificationCodec.decode(verification)
        val supported = report?.segments.orEmpty().count { segment ->
            segment.status == CitedAnswerVerifier.Status.SUPPORTED && segment.markers.isNotEmpty() &&
                segment.markers.all { marker -> whole(report?.validCitations?.get(marker)) }
        }
        val derived = report?.segments.orEmpty().count { it.status == CitedAnswerVerifier.Status.DERIVED }
        val unchecked = report?.segments.orEmpty().count { it.status == CitedAnswerVerifier.Status.PLAIN ||
            it.status == CitedAnswerVerifier.Status.INFERRED }
        val unverified = report?.segments.orEmpty().size?.minus(supported + derived + unchecked) ?: 0
        val noEvidence = report?.mode != CitedAnswerVerifier.Mode.RESEARCH || supported == 0
        val text = when (language) {
            Language.AR -> if (noEvidence) {
                "ما عندي دليل محفوظ يكفي لتأكيد موثوقية الجواب السابق. ما تحقّقت منه من جديد."
            } else {
                "بحسب فحص الجواب السابق، $supported مقطع مدعوم باقتباس، و$derived مشتقّ من الأدلة أو الحسابات، " +
                    "و$unverified غير موثّق، و$unchecked لم يصنّفه الفحص. هيدا وصف للدليل المحفوظ، مش تأكيد لصحة كل الجواب."
            }
            Language.EN -> if (noEvidence) {
                "I don’t have enough saved evidence to confirm the reliability of the previous answer. I haven’t rechecked it."
            } else {
                "The previous check marked $supported segments as quote-backed, $derived as derived, $unverified as unverified, " +
                    "and $unchecked as unclassified. That describes the saved evidence, not the accuracy of the entire answer."
            }
            Language.FR -> if (noEvidence) {
                "Je n’ai pas assez d’éléments enregistrés pour confirmer la fiabilité de la réponse précédente. Je ne l’ai pas vérifiée de nouveau."
            } else {
                "Le contrôle précédent a classé $supported passages comme étayés par des citations, $derived comme dérivés, " +
                    "$unverified comme non vérifiés et $unchecked comme non classés. Cela décrit les preuves enregistrées, pas l’exactitude de toute la réponse."
            }
        }
        return AgentAnswer(JSONObject().put("mode", "chat").put("answer", text)
            .put("citations", JSONArray()).toString(), emptyList(), 0)
    }

    /**
     * Owner's rule (Dec 12 2026): no canned answer picked by matching his words. Instead the model always knows what
     * Eagle's checker found in its previous answer, and answers any question about it in his own words.
     */
    fun evidenceNote(verification: String?): String? {
        val report = VerificationCodec.decode(verification) ?: return null
        val supported = report.segments.count { segment -> segment.status == CitedAnswerVerifier.Status.SUPPORTED &&
            segment.markers.isNotEmpty() && segment.markers.all { m ->
                report.validCitations[m]?.let { !it.sourceId.isNullOrBlank() && !it.quote.isNullOrBlank() } == true } }
        val derived = report.segments.count { it.status == CitedAnswerVerifier.Status.DERIVED }
        val unchecked = report.segments.count { it.status == CitedAnswerVerifier.Status.PLAIN }
        val own = report.segments.count { it.status == CitedAnswerVerifier.Status.INFERRED }
        val unverified = report.segments.size - supported - derived - unchecked - own
        return if (report.mode != CitedAnswerVerifier.Mode.RESEARCH || supported == 0)
            "Eagle's checker on your previous answer: no saved quote evidence backs it; if he asks how reliable it was, say so " +
                "plainly (there is no saved evidence and it was not rechecked)."
        else "Eagle's checker on your previous answer: $supported segment(s) backed by saved quotes, $derived derived from " +
            "the evidence or calculations, $own your own conclusion, $unverified unverified, $unchecked not classified. If he asks how reliable it was, " +
            "report this; it describes the saved evidence, not the truth of the whole answer."
    }

    fun attachEvidence(system: JSONArray, verification: String?): JSONArray =
        evidenceNote(verification)?.let { JSONArray(system.toString()).put(JSONObject().put("role", "system")
            .put("content", it)) } ?: system
}
