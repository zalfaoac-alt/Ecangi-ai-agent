package org.ecangi.agent.iaaa

import org.json.JSONObject
import org.json.JSONArray

object ProviderFailure {
    class Exception : java.io.IOException()

    /** Thrown to the chat screen so a failed send keeps its bubble with Retry; [text] is the owner's message. */
    class Unavailable(val text: String) : java.io.IOException(text)

    fun unavailableOrNull(response: AgentAnswer, prompt: String): Unavailable? =
        if (!isFailure(response, prompt)) null
        else Unavailable(runCatching { JSONObject(response.text).getString("answer") }.getOrDefault(response.text))

    /** CONNECTION: the model could not be reached. EMPTY: it answered nothing. INCOMPLETE: the step limit
     *  was reached on a task (an attachment) where partial web extracts must never be shown. */
    enum class Kind {
        CONNECTION, EMPTY, INCOMPLETE, TIMEOUT, SERVER, REQUEST, MODEL, BLOCKED, INVALID_RESPONSE, SECURE_CONNECTION
    }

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
        Kind.TIMEOUT -> pick(lang, "استغرقت الخدمة وقتاً أطول من المسموح، فأوقفتُ الطلب. حاول مجدداً.",
            "The service took too long, so the request was stopped. Please try again.",
            "Le service a mis trop de temps, la demande a été arrêtée. Veuillez réessayer.")
        Kind.SERVER -> pick(lang, "خدمة الذكاء الاصطناعي مشغولة أو غير متاحة الآن. حاول لاحقاً.",
            "The AI service is busy or unavailable. Try again later.", "Le service est occupé ou indisponible. Réessayez plus tard.")
        Kind.REQUEST -> pick(lang, "رفض المزوّد صيغة الطلب أو أحد خياراته.",
            "The provider rejected the request or its settings.",
            "Le fournisseur a rejeté la demande ou ses paramètres.")
        Kind.MODEL -> pick(lang, "النموذج المطلوب غير متاح الآن.", "The requested model is unavailable.", "Le modèle demandé est indisponible.")
        Kind.BLOCKED -> pick(lang, "لم يُرجع المزوّد إجابة قابلة للعرض.", "The provider did not return a displayable answer.",
            "Le fournisseur n’a pas renvoyé de réponse affichable.")
        Kind.INVALID_RESPONSE -> pick(lang, "أعاد المزوّد استجابة غير صالحة. لم أعرض نتيجتها.",
            "The provider returned an invalid response. It was not displayed.", "Le fournisseur a renvoyé une réponse invalide. Elle n’a pas été affichée.")
        Kind.SECURE_CONNECTION -> pick(lang, "تعذّر إنشاء اتصال آمن بالمزوّد.",
            "Could not establish a secure connection with the provider.", "La connexion sécurisée au fournisseur n’a pas pu être établie.")
        Kind.INCOMPLETE -> when (lang) {
            "ar" -> "لم أتمكن من إكمال طلبك ضمن عدد الخطوات المسموح، ولم أعرض أي نتيجة غير موثوقة. جرّب طلباً أقصر أو أكثر تحديداً."
            "fr" -> "Je n’ai pas pu terminer votre demande dans la limite d’étapes autorisée, et aucun résultat non fiable n’est affiché. Essayez une demande plus courte ou plus précise."
            else -> "I could not complete your request within the allowed number of steps, and no unreliable result is shown. Try a shorter or more specific request."
        }
    }

    private fun kind(error: ProviderErrors.Kind): Kind? = when (error) {
        ProviderErrors.Kind.DNS, ProviderErrors.Kind.CONNECTION, ProviderErrors.Kind.TRANSPORT -> Kind.CONNECTION
        ProviderErrors.Kind.TIMEOUT -> Kind.TIMEOUT
        ProviderErrors.Kind.SERVER -> Kind.SERVER
        ProviderErrors.Kind.REQUEST -> Kind.REQUEST
        ProviderErrors.Kind.MODEL_UNAVAILABLE -> Kind.MODEL
        ProviderErrors.Kind.BLOCKED -> Kind.BLOCKED
        ProviderErrors.Kind.EMPTY_RESPONSE -> Kind.EMPTY
        ProviderErrors.Kind.PROTOCOL -> Kind.INVALID_RESPONSE
        ProviderErrors.Kind.TLS -> Kind.SECURE_CONNECTION
        else -> null
    }

    private fun pick(lang: String, ar: String, en: String, fr: String) = when (lang) {
        "ar" -> ar; "fr" -> fr; else -> en
    }

    /** Never display remote response bodies, arbitrary errors, credentials, or private request contents. */
    fun presentation(error: Throwable, lang: String): String? {
        val failure = ProviderErrors.classify(error)
        val vendor = if (failure.vendor == ProviderErrors.Vendor.GEMINI) "Gemini" else "DeepSeek"
        return when (failure.kind) {
            ProviderErrors.Kind.MISSING_KEY -> if (vendor == "Gemini")
                pick(lang, "تحليل الصور يحتاج إلى مفتاح Gemini: الإعدادات > مفتاح Gemini.",
                    "Image analysis needs a Gemini API key: Settings > Gemini key.",
                    "L’analyse d’images nécessite une clé Gemini : Réglages > clé Gemini.")
                else pick(lang, "أدخل مفتاح DeepSeek في الإعدادات.",
                    "Set your DeepSeek API key in Settings.", "Saisissez votre clé API DeepSeek dans les Réglages.")
            ProviderErrors.Kind.AUTHENTICATION, ProviderErrors.Kind.PERMISSION -> pick(lang,
                "رفضت $vendor الوصول. تحقق من المفتاح وصلاحياته في الإعدادات.",
                "$vendor rejected access. Check the API key and its permissions in Settings.",
                "$vendor a refusé l’accès. Vérifiez la clé API et ses autorisations dans les Réglages.")
            ProviderErrors.Kind.BILLING -> pick(lang, "رصيد $vendor لا يكفي. تحقق من الرصيد قبل إعادة المحاولة.",
                "The $vendor balance is insufficient. Check the balance before retrying.",
                "Le solde $vendor est insuffisant. Vérifiez-le avant de réessayer.")
            ProviderErrors.Kind.RATE_LIMIT -> pick(lang, "بلغت حدّ الاستخدام لدى $vendor. انتظر أو تحقق من الحصة.",
                "$vendor's usage limit was reached. Wait or check your quota.",
                "La limite d’utilisation de $vendor a été atteinte. Patientez ou vérifiez votre quota.")
            ProviderErrors.Kind.MODEL_UNAVAILABLE -> if (vendor == "Gemini")
                pick(lang, "نموذج تحليل الصور غير متاح حالياً.", "Image analysis model unavailable.",
                    "Le modèle d’analyse d’images est indisponible.")
                else message(lang, Kind.MODEL)
            ProviderErrors.Kind.SERVER -> if (error is GeminiBusy)
                pick(lang, "خدمة تحليل الصور مشغولة الآن. حاول بعد قليل.", "The image analysis service is busy. Try again shortly.",
                    "Le service d’analyse d’images est occupé. Réessayez dans un instant.")
                else message(lang, Kind.SERVER)
            else -> kind(failure.kind)?.let { message(lang, it) }
        }
    }

    fun from(error: Throwable, prompt: String, rounds: Int): AgentAnswer {
        val lang = ToolLimitEnding.languageOf(ActionPolicy.userQuestion(prompt))
        val safe = presentation(error, lang) ?: message(lang, Kind.CONNECTION)
        return AgentAnswer(JSONObject().put("mode", "chat").put("answer", safe)
            .put("citations", JSONArray()).toString(), emptyList(), rounds, ProviderErrors.classify(error))
    }

    fun answer(prompt: String, rounds: Int, kind: Kind = Kind.CONNECTION): AgentAnswer {
        val text = message(ToolLimitEnding.languageOf(ActionPolicy.userQuestion(prompt)), kind)
        return AgentAnswer(JSONObject().put("mode", "chat").put("answer", text)
            .put("citations", JSONArray()).toString(), emptyList(), rounds, ProviderErrors.Failure(when (kind) {
                Kind.CONNECTION -> ProviderErrors.Kind.CONNECTION
                Kind.TIMEOUT -> ProviderErrors.Kind.TIMEOUT
                Kind.SERVER -> ProviderErrors.Kind.SERVER
                Kind.EMPTY -> ProviderErrors.Kind.EMPTY_RESPONSE
                Kind.SECURE_CONNECTION -> ProviderErrors.Kind.TLS
                Kind.BLOCKED -> ProviderErrors.Kind.BLOCKED
                Kind.REQUEST -> ProviderErrors.Kind.REQUEST
                Kind.MODEL -> ProviderErrors.Kind.MODEL_UNAVAILABLE
                else -> ProviderErrors.Kind.PROTOCOL
            }))
    }
}
