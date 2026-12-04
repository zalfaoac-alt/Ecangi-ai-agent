package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.ToolLimitEnding

/** Maps a failed send to one plain message in the owner's language, by error type, never by guessing. */
object ChatErrorText {
    fun forError(e: Throwable, question: String): String {
        val lang = ToolLimitEnding.languageOf(question)
        fun pick(ar: String, en: String, fr: String) = when (lang) { "ar" -> ar; "fr" -> fr; else -> en }
        if (e is ProviderFailure.Unavailable) return e.text
        ProviderFailure.presentation(e, lang)?.let { return it }
        return when {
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
            else -> pick("تعذّر إكمال الطلب. لم أعرض نتيجة غير مؤكدة.",
                "The request could not be completed. No unverified result was displayed.",
                "La demande n’a pas pu être terminée. Aucun résultat non vérifié n’a été affiché.")
        }
    }
}
