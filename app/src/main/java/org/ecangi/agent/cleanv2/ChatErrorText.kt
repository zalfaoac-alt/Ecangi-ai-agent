package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.DeepSeekKeyMissing
import org.ecangi.agent.iaaa.GeminiBusy
import org.ecangi.agent.iaaa.GeminiKeyMissing
import org.ecangi.agent.iaaa.GeminiModelUnavailable
import org.ecangi.agent.iaaa.ModelTransportRetry
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.ToolLimitEnding

/** Maps a failed send to one plain message in the owner's language, by error type, never by guessing. */
object ChatErrorText {
    fun forError(e: Throwable, question: String): String {
        val lang = ToolLimitEnding.languageOf(question)
        fun pick(ar: String, en: String, fr: String) = when (lang) { "ar" -> ar; "fr" -> fr; else -> en }
        val message = e.message.orEmpty()
        return when {
            e is DeepSeekKeyMissing -> pick("أدخل مفتاح DeepSeek في الإعدادات.",
                "Set your DeepSeek API key in Settings.", "Saisissez votre clé API DeepSeek dans les Réglages.")
            e is GeminiKeyMissing -> pick("تحليل الصور يحتاج إلى مفتاح Gemini: الإعدادات > مفتاح Gemini.",
                "Image analysis needs a Gemini API key: Settings > Gemini key.",
                "L’analyse d’images nécessite une clé Gemini : Réglages > clé Gemini.")
            e is GeminiModelUnavailable -> pick("نموذج تحليل الصور غير متاح حالياً.",
                "Image analysis model unavailable.", "Le modèle d’analyse d’images est indisponible.")
            e is GeminiBusy -> pick("خدمة تحليل الصور مشغولة الآن. حاول بعد قليل.",
                "The image analysis service is busy. Please try again shortly.",
                "Le service d’analyse d’images est occupé. Réessayez dans un instant.")
            message.contains("Gemini Vision HTTP 401") || message.contains("Gemini Vision HTTP 403") ->
                pick("رفضت Gemini المفتاح. تحقق من مفتاح Gemini في الإعدادات.",
                    "Gemini rejected the API key. Check the Gemini key in Settings.",
                    "Gemini a refusé la clé API. Vérifiez la clé Gemini dans les Réglages.")
            message.contains("HTTP 401") || message.contains("HTTP 403") ->
                pick("رفضت DeepSeek المفتاح. تحقق من مفتاح DeepSeek في الإعدادات.",
                    "DeepSeek rejected the API key. Check it in Settings.",
                    "DeepSeek a refusé la clé API. Vérifiez-la dans les Réglages.")
            ModelTransportRetry.isNetwork(e) -> ProviderFailure.message(lang, ProviderFailure.Kind.CONNECTION)
            else -> pick("فشل الطلب: ", "Request failed: ", "La demande a échoué : ") +
                (e.message ?: e.javaClass.simpleName).take(140)
        }
    }
}
