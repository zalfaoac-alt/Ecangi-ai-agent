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
    private val ACCESS_DENIED = Regex("""\bHTTP (?:401|403)\b""")
    private val DEEPSEEK_ACCESS = Regex("""^DeepSeek HTTP (?:401|403)\b""")
    private val GEMINI_ACCESS = Regex("""^Gemini Vision HTTP (?:401|403)\b""")
    fun forError(e: Throwable, question: String): String {
        val lang = ToolLimitEnding.languageOf(question)
        fun pick(ar: String, en: String, fr: String) = when (lang) { "ar" -> ar; "fr" -> fr; else -> en }
        val message = e.message.orEmpty()
        return when {
            e is DeepResearchCompletion.Incomplete -> pick(
                "لم يكتمل البحث المعمّق. لم أستبدله بجواب عادي. حاول مجدداً.",
                "In-depth research did not complete. It was not replaced with a regular answer. Please try again.",
                "La recherche approfondie n’a pas abouti. Elle n’a pas été remplacée par une réponse ordinaire. Veuillez réessayer.")
            e is org.ecangi.agent.iaaa.photos.AttachmentTransferDenied -> pick(
                "لم يُرسَل المرفق إلى Gemini لعدم وجود موافقة.",
                "The attachment was not sent to Gemini because it was not approved.",
                "La pièce jointe n’a pas été envoyée à Gemini faute d’autorisation.")
            e is ModelAttachmentConsent.Refused -> if (e.oversized) pick(
                "لم يُرسَل نص المرفق إلى DeepSeek لأنه أطول من المعاينة الكاملة. جرّب ملفًا أقصر.",
                "The attachment text was not sent to DeepSeek because it is too long to review in full. Try a shorter file.",
                "Le texte de la pièce jointe n’a pas été envoyé à DeepSeek : il est trop long pour être relu intégralement.")
            else pick("لم يُرسَل نص المرفق إلى DeepSeek لعدم وجود موافقة.",
                "The attachment text was not sent to DeepSeek because it was not approved.",
                "Le texte de la pièce jointe n’a pas été envoyé à DeepSeek faute d’autorisation.")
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
            GEMINI_ACCESS.containsMatchIn(message) ->
                pick("رفضت Gemini المفتاح. تحقق من مفتاح Gemini في الإعدادات.",
                    "Gemini rejected the API key. Check the Gemini key in Settings.",
                    "Gemini a refusé la clé API. Vérifiez la clé Gemini dans les Réglages.")
            message.startsWith("DeepSeek HTTP 402") -> pick("رصيد DeepSeek نفد أو لا يكفي. اشحن الرصيد على موقع DeepSeek ثم أعد المحاولة.",
                "Your DeepSeek balance is empty or too low. Top it up on the DeepSeek website, then retry.",
                "Votre solde DeepSeek est épuisé ou insuffisant. Rechargez-le sur le site DeepSeek, puis réessayez.")
            message.startsWith("DeepSeek HTTP 429") -> pick("بلغت حدّ الاستخدام المسموح لدى DeepSeek مؤقتاً. انتظر قليلاً ثم أعد المحاولة.",
                "DeepSeek's usage limit was reached for now. Wait a moment, then retry.",
                "La limite d’utilisation de DeepSeek est atteinte pour l’instant. Patientez un peu, puis réessayez.")
            DEEPSEEK_ACCESS.containsMatchIn(message) ->
                pick("رفضت DeepSeek المفتاح. تحقق من مفتاح DeepSeek في الإعدادات.",
                    "DeepSeek rejected the API key. Check it in Settings.",
                    "DeepSeek a refusé la clé API. Vérifiez-la dans les Réglages.")
            ACCESS_DENIED.containsMatchIn(message) -> pick(
                "رفضت الخدمة الوصول. تحقّق من الصلاحيات ثم حاول مجدداً.",
                "The service denied access. Check your permissions and try again.",
                "Le service a refusé l’accès. Vérifiez vos autorisations, puis réessayez.")
            ModelTransportRetry.isNetwork(e) -> ProviderFailure.message(lang, ProviderFailure.Kind.CONNECTION)
            else -> pick("لم يكتمل الطلب. جرّب مرة أخرى.", "The request did not complete. Please try again.",
                "La demande n’a pas abouti. Veuillez réessayer.")
        }
    }
}
