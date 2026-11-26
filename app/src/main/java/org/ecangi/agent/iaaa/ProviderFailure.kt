package org.ecangi.agent.iaaa

import org.json.JSONObject
import org.json.JSONArray

object ProviderFailure {
    class Exception : java.io.IOException()
    fun isFailure(response: AgentAnswer, prompt: String): Boolean =
        response.toolResults.isEmpty() && response.text == answer(prompt, response.modelRounds).text

    fun answer(prompt: String, rounds: Int): AgentAnswer {
        val message = when (ToolLimitEnding.languageOf(ActionPolicy.userQuestion(prompt))) {
            "ar" -> "تعذّر الوصول إلى خدمة الذكاء الاصطناعي (مشكلة اتصال). لم يكتمل طلبك، ولم أعرض أي نتيجة غير موثوقة. حاول مجدداً."
            "fr" -> "Impossible de joindre le service d’intelligence artificielle (problème de connexion). Votre demande n’a pas été terminée et aucun résultat non fiable n’est affiché. Veuillez réessayer."
            else -> "Could not reach the AI service (connection problem). Your request was not completed and no unreliable result is shown. Please try again."
        }
        return AgentAnswer(JSONObject().put("mode", "chat").put("answer", message)
            .put("citations", JSONArray()).toString(), emptyList(), rounds)
    }
}
