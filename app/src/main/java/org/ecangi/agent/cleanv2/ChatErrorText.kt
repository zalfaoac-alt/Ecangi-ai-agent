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
            e is ProviderFailure.Unavailable -> e.text
            e is java.io.InterruptedIOException && e !is java.net.SocketTimeoutException -> pick(
                "استغرقت الخدمة وقتاً أطول من المسموح، فأوقفتُ الطلب. حاول مجدداً.",
                "The service took too long, so the request was stopped. Please try again.",
                "Le service a mis trop de temps, la demande a été arrêtée. Veuillez réessayer.")
            e is DeepSeekKeyMissing -> pick("أدخل مفتاح DeepSeek في الإعدادات.",
                "Set your DeepSeek API key in Settings.", "Saisissez votre clé API DeepSeek dans les Réglages.")
            e is GeminiKeyMissing -> pick("تحليل الصور يحتاج إلى مفتاح Gemini: الإعدادات > مفتاح Gemini.",
                "Image analysis needs a Gemini API key: Settings > Gemini key.",
                "L’analyse d’images nécessite une clé Gemini : Réglages > clé Gemini.")
            e is GeminiModelUnavailable -> pick("نموذج تحليل الصور غير متاح حالياً.",
                "Image analysis model unavailable.", "Le modèle d’analyse d’images est indisponible.")
            e is GeminiBusy && e.code == 429 -> pick(
                "بلغ مفتاح Gemini حدّ الاستخدام المجاني (HTTP 429). انتظر قليلاً أو حتى الغد، أو تحقق من حصتك في Google AI Studio.",
                "Your Gemini key reached its free usage limit (HTTP 429). Wait a while or until tomorrow, or check your quota in Google AI Studio.",
                "Votre clé Gemini a atteint sa limite d’utilisation gratuite (HTTP 429). Patientez ou réessayez demain, ou vérifiez votre quota dans Google AI Studio.")
            e is GeminiBusy -> pick("خدمة تحليل الصور مشغولة الآن (HTTP ${e.code}). حاول بعد قليل.",
                "The image analysis service is busy (HTTP ${e.code}). Please try again shortly.",
                "Le service d’analyse d’images est occupé (HTTP ${e.code}). Réessayez dans un instant.")
            e is ImageAnalysisIssue -> when (e.reason) {
                ImageAnalysisIssue.Reason.UNSUPPORTED -> pick("صيغة الصورة غير مدعومة. استعمل JPEG أو PNG أو WebP.",
                    "Image format unsupported. Use JPEG, PNG or WebP.", "Format non pris en charge. Utilisez JPEG, PNG ou WebP.")
                ImageAnalysisIssue.Reason.CORRUPT -> pick("الصورة تالفة أو لا يمكن فتحها.", "The image is damaged or cannot be opened.",
                    "L’image est endommagée ou illisible.")
                ImageAnalysisIssue.Reason.TOO_LARGE -> pick("الصورة أكبر من الحد الآمن للهاتف. قلّل حجمها وأرفقها مجددًا.",
                    "The image exceeds the phone’s safe size limit. Resize it and attach it again.",
                    "L’image dépasse la limite sûre. Redimensionnez-la puis joignez-la à nouveau.")
                ImageAnalysisIssue.Reason.SEND_FAILED -> pick("تعذّر إرسال الصورة أو الحصول على نتيجة تحليل. لم تُحلّل الصورة.",
                    "The image could not be sent or returned no analysis.", "L’envoi a échoué ou n’a fourni aucune analyse.")
            }
            e is DocumentUnreadable -> when (e.reason) {
                DocumentUnreadable.Reason.ENCRYPTED -> pick("هذا الملف PDF محمي بكلمة سر، لذلك لا أستطيع قراءته.",
                    "This PDF is password-protected, so I cannot read it.",
                    "Ce PDF est protégé par un mot de passe, je ne peux donc pas le lire.")
                DocumentUnreadable.Reason.CORRUPT -> pick("الملف تالف أو بصيغة غير مدعومة، لذلك لا أستطيع قراءته.",
                    "The file is damaged or in an unsupported format, so I cannot read it.",
                    "Le fichier est endommagé ou dans un format non pris en charge, je ne peux donc pas le lire.")
                DocumentUnreadable.Reason.EMPTY -> pick("الملف فارغ: لا يحتوي على نص أو صفحات يمكن قراءتها.",
                    "The file is empty: it has no readable text or pages.",
                    "Le fichier est vide : il ne contient ni texte ni pages lisibles.")
            }
            message.contains("Gemini Vision HTTP 401") || message.contains("Gemini Vision HTTP 403") ->
                pick("رفضت Gemini المفتاح. تحقق من مفتاح Gemini في الإعدادات.",
                    "Gemini rejected the API key. Check the Gemini key in Settings.",
                    "Gemini a refusé la clé API. Vérifiez la clé Gemini dans les Réglages.")
            message.contains("DeepSeek HTTP 402") -> pick("رصيد DeepSeek نفد أو لا يكفي. اشحن الرصيد على موقع DeepSeek ثم أعد المحاولة.",
                "Your DeepSeek balance is empty or too low. Top it up on the DeepSeek website, then retry.",
                "Votre solde DeepSeek est épuisé ou insuffisant. Rechargez-le sur le site DeepSeek, puis réessayez.")
            message.contains("DeepSeek HTTP 429") -> pick("بلغت حدّ الاستخدام المسموح لدى DeepSeek مؤقتاً. انتظر قليلاً ثم أعد المحاولة.",
                "DeepSeek's usage limit was reached for now. Wait a moment, then retry.",
                "La limite d’utilisation de DeepSeek est atteinte pour l’instant. Patientez un peu, puis réessayez.")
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
