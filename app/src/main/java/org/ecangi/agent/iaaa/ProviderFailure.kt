package org.ecangi.agent.iaaa

import org.json.JSONObject
import org.json.JSONArray

object ProviderFailure {
    class Exception : java.io.IOException()

    /** Thrown to the chat screen so a failed send keeps its bubble with Retry; [text] is the owner's message. */
    open class Unavailable(val text: String) : java.io.IOException(text)

    /** The request or its reply is larger than the chosen model takes: asking again changes nothing. */
    open class TooLarge(text: String) : Unavailable(text)

    /** The connection was lost after the request may have left: whether it was answered is not known. */
    class Uncertain(text: String) : Unavailable(text)

    /** The one call promised after two cut deep replies failed too: nobody asks again, neither a retry nor another service. */
    class LastTry : Unavailable("The one extra call after two cut replies failed.")

    /** True when the request itself must end; after a [LastTry] what was already done is still shown. */
    fun ends(e: Throwable): Boolean = e is Unavailable && e !is LastTry

    fun unavailableOrNull(response: AgentAnswer, prompt: String): Unavailable? =
        if (!isFailure(response, prompt)) null
        else Unavailable(runCatching { JSONObject(response.text).getString("answer") }.getOrDefault(response.text))

    /** CONNECTION: the model could not be reached. EMPTY: it answered nothing. INCOMPLETE: the step limit
     *  was reached on a task (an attachment) where partial web extracts must never be shown. */
    enum class Kind { CONNECTION, EMPTY, INCOMPLETE }

    fun isFailure(response: AgentAnswer, prompt: String): Boolean = response.toolResults.isEmpty() &&
        Kind.values().any { response.text == answer(prompt, response.modelRounds, it).text }

    fun message(lang: String, kind: Kind): String = when (kind) {
        Kind.CONNECTION -> when (lang) {
            "ar" -> "تعذّر الوصول إلى خدمة الذكاء الاصطناعي (مشكلة اتصال). لم يكتمل طلبك، ولم أعرض أي نتيجة غير موثوقة. حاول مجدداً."
            "fr" -> "Impossible de joindre le service d’intelligence artificielle (problème de connexion). Votre demande n’a pas été terminée et aucun résultat non fiable n’est affiché. Veuillez réessayer."
            else -> "Could not reach the AI service (connection problem). Your request was not completed and no unreliable result is shown. Please try again."
        }
        Kind.EMPTY -> when (lang) {
            "ar" -> "لم تُرجع خدمة الذكاء الاصطناعي أي إجابة. لم يكتمل طلبك، ولم أعرض أي نتيجة غير موثوقة. حاول مجدداً."
            "fr" -> "Le service d’intelligence artificielle n’a renvoyé aucune réponse. Votre demande n’a pas été terminée et aucun résultat non fiable n’est affiché. Veuillez réessayer."
            else -> "The AI service returned no answer. Your request was not completed and no unreliable result is shown. Please try again."
        }
        Kind.INCOMPLETE -> when (lang) {
            "ar" -> "لم أتمكن من إكمال طلبك ضمن عدد الخطوات المسموح، ولم أعرض أي نتيجة غير موثوقة. جرّب طلباً أقصر أو أكثر تحديداً."
            "fr" -> "Je n’ai pas pu terminer votre demande dans la limite d’étapes autorisée, et aucun résultat non fiable n’est affiché. Essayez une demande plus courte ou plus précise."
            else -> "I could not complete your request within the allowed number of steps, and no unreliable result is shown. Try a shorter or more specific request."
        }
    }

    /** Tools whose completed results the owner must still see even when the model fails afterwards. */
    val NATIVE_RECEIPT_TOOLS = setOf("council_ask", "mcp_act", "mcp_read", "mcp_add_server")

    /**
     * The failure answer. Results of external calls that already happened ([observations], native receipts only) are
     * kept, so the owner sees what was really sent and returned; with them the answer is not a bare failure.
     */
    fun answer(prompt: String, rounds: Int, kind: Kind = Kind.CONNECTION,
               observations: List<ToolExecutionRecord> = emptyList()): AgentAnswer {
        val text = message(ToolLimitEnding.languageOf(ActionPolicy.userQuestion(prompt)), kind)
        return AgentAnswer(JSONObject().put("mode", "chat").put("answer", text)
            .put("citations", JSONArray()).toString(), observations.filter { it.name in NATIVE_RECEIPT_TOOLS }, rounds)
    }

    /** The model answered nothing: the real tool records are still kept. */
    fun empty(prompt: String, rounds: Int, observations: List<ToolExecutionRecord>) =
        answer(prompt, rounds, Kind.EMPTY, observations)

    /** The model went away during round [round]: the real tool records are still kept. */
    fun gone(prompt: String, round: Int, observations: List<ToolExecutionRecord>) =
        answer(prompt, round + 1, observations = observations)
}
