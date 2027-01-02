package org.ecangi.agent.iaaa.research

import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.ToolExecutionRecord

/** What the owner reads when a deep research could not finish: the real cause and the next step, in his language. */
internal object DeepResearchText {
    internal enum class Cause { MODEL, SEARCH_DOWN, NO_RESULTS, PAGES_UNREADABLE, TOO_LITTLE }

    /** Read from the receipts of this run only. */
    fun cause(records: List<ToolExecutionRecord>): Cause {
        val searches = records.filter { it.name == "web_search" }
        val answered = searches.mapNotNull(DeepResearchGate::receipt).filter { it.isNull("error") }
        return when {
            DeepResearchGate.assess(records).distinctPages > 0 -> Cause.TOO_LITTLE
            searches.isEmpty() && records.any { it.name == "deep_research_provider" } -> Cause.MODEL
            answered.isEmpty() -> Cause.SEARCH_DOWN
            answered.all { (it.optJSONArray("results")?.length() ?: 0) == 0 } -> Cause.NO_RESULTS
            else -> Cause.PAGES_UNREADABLE
        }
    }

    fun ending(cause: Cause, lang: String): String = when (cause) {
        Cause.MODEL -> say(lang, "لم أستطع إكمال البحث: نموذج الذكاء لم يُجب. حاول بعد قليل.",
            "Recherche inachevée : le modèle n’a pas répondu. Réessayez dans un instant.",
            "I could not finish the research: the AI model did not answer. Please try again shortly.")
        Cause.SEARCH_DOWN -> say(lang,
            "لم أستطع البحث: خدمة البحث لم تُجب. حاول بعد قليل، أو أضف مفتاح Tavily أو Exa من الإعدادات.",
            "Recherche impossible : le service n’a pas répondu. Réessayez, ou ajoutez une clé Tavily ou Exa " +
                "dans les Réglages.",
            "I could not search: the search service did not answer. Try again shortly, or add a Tavily or Exa " +
                "key in Settings.")
        Cause.NO_RESULTS -> say(lang, "بحثت ولم أجد أي نتيجة. جرّب وصفاً آخر أو تفاصيل أكثر.",
            "Aucun résultat trouvé. Essayez une autre formulation ou plus de détails.",
            "I searched and found no results. Try other words or more detail.")
        Cause.PAGES_UNREADABLE -> say(lang,
            "وجدت نتائج، لكن لم تُفتح أي صفحة منها، فلا أستطيع الاستشهاد بها. حاول مجدداً.",
            "J’ai trouvé des résultats, mais aucune page ne s’est ouverte ; je ne peux donc rien citer. Réessayez.",
            "I found results, but none of the pages opened, so I have nothing I can cite. Please try again.")
        Cause.TOO_LITTLE -> say(lang, "قرأت صفحات، لكنها لم تكفِ لصياغة خلاصة موثّقة.",
            "J’ai lu des pages, mais elles ne suffisent pas pour une synthèse fiable.",
            "I read some pages, but they were not enough for a supported summary.")
    }

    /** A budget that ran out, a missing key or a blocked provider: said as it is, never as "no pages found". */
    fun rethrowIfBlocked(failure: Exception?, pages: Int) {
        if (pages == 0 && failure is ProviderFailure.Unavailable) throw failure
    }

    /** What stayed open, by name: that is what he can act on. */
    fun notice(pages: Int, plan: DeepResearchGate.Coverage?, lang: String): String = when {
        pages == 0 -> say(lang, "لم أقرأ أي صفحة في هذا البحث.", "Aucune page n’a pu être lue pour cette recherche.",
            "No page could be read for this research.")
        plan == null || plan.short.isEmpty() && plan.unsure.isEmpty() ->
            say(lang, "لم يثبت أن البحث اكتمل.", "Rien ne prouve que la recherche soit complète.",
            "Nothing proves that this research is complete.")
        else -> listOf(say(lang, "لم أجد جواباً كاملاً عن: ", "Sans réponse complète : ",
            "Not fully answered: ") to plan.short,
            say(lang, "وجدت معلومات، ولم يثبت أنها الجواب الكامل عن: ",
                "Trouvé, mais rien n’établit que la réponse soit complète : ",
                "Something was found, but not established as the whole answer: ") to plan.unsure)
            .filter { it.second.isNotEmpty() }.joinToString("\n") { it.first + it.second.joinToString("; ") }
    }

    fun partlyRead(sites: List<String>, lang: String): String = if (sites.isEmpty()) "" else
        say(lang, "لم أستطع قراءة الصفحة كاملة في: ", "Page lue en partie seulement : ",
            "Only part of the page could be read on: ") +
            sites.joinToString("; ")

    fun goalNotice(result: ResearchGoalAssessment.Result, lang: String): String = when (result.status) {
        ResearchGoalAssessment.Status.ASSESSED -> ""
        ResearchGoalAssessment.Status.NOT_ASSESSED -> say(lang,
            "لم يثبت اكتمال أهداف البحث.", "La couverture des objectifs n’est pas établie.",
            "Completion of the research objectives is not established.")
        ResearchGoalAssessment.Status.SYNTHESIS_UNAVAILABLE -> say(lang,
            "البحث غير مكتمل: لم يتوفر تقرير تحليلي.", "Recherche inachevée : synthèse indisponible.",
            "Research incomplete: a synthesized report was unavailable.")
        ResearchGoalAssessment.Status.INCOMPLETE -> say(lang,
            "أهداف لم تُستوفَ: ", "Objectifs non satisfaits : ", "Objectives not fulfilled: ") +
            result.missing.joinToString("; ")
    }

    private fun say(lang: String, ar: String, fr: String, en: String) = when (lang) { "ar" -> ar; "fr" -> fr
        else -> en }
}
