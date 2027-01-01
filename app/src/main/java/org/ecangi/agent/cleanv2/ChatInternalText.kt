package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.deepmemory.MemorySwitch

/** Eagle's inner refusals are written for the log. He reads what each one means for him, in his own language. */
internal object ChatInternalText {
    private val code = Regex("[A-Z][A-Z0-9]*(?:_[A-Z0-9]+)+")

    /** A sentence already written for him passes unchanged. */
    fun of(failure: ProviderFailure.Unavailable, pick: (String, String, String) -> String): String {
        val text = failure.text
        return when {
            text.startsWith("Provider request outcome is uncertain") -> pick(
                "انقطع الرد ولا أعرف إن كانت الخدمة قد أنجزت الطلب، فلم أكرره من تلقاء نفسي. أعد الإرسال إن أردت.",
                "The reply was cut and I cannot tell whether the service finished, so I did not " +
                    "repeat it. Send it again if you wish.",
                "La réponse a été coupée et j’ignore si le service a terminé ; je ne l’ai donc pas " +
                    "répétée. Renvoyez-la si vous le souhaitez.")
            text.startsWith("Selected model context limit") -> pick(
                "المحادثة أو الملف أطول مما يقبله النموذج المختار. ابدأ محادثة جديدة أو أرفق جزءاً أصغر.",
                "The conversation or file is longer than the chosen model accepts. Start a new chat " +
                    "or attach a smaller part.",
                "La conversation ou le fichier dépasse ce que le modèle choisi accepte. Ouvrez une " +
                    "nouvelle discussion ou joignez une partie plus petite.")
            text.startsWith("Model reply exceeds") -> pick(
                "رد النموذج أكبر من أن يُقرأ. اطلب جواباً أقصر.",
                "The model's reply is too large to read. Ask for a shorter answer.",
                "La réponse du modèle est trop longue pour être lue. Demandez une réponse plus courte.")
            text.startsWith("Local usage") || text.startsWith("Budget was not saved") -> pick(
                "لم أرسل السؤال: تعذّر حفظ حساب الكلفة على هاتفك. تأكد من وجود مساحة خالية ثم احفظ الميزانية من جديد.",
                "I did not send the question: the cost record could not be saved on your phone. " +
                    "Check the free space, then save the budget again.",
                "Je n’ai pas envoyé la question : le relevé des coûts n’a pas pu être enregistré. " +
                    "Vérifiez l’espace libre, puis enregistrez de nouveau le budget.")
            text.startsWith("Free provider reported a charge") -> pick(
                "أوقفتُ الطلب: الخدمة المجانية أبلغت عن كلفة.",
                "I stopped the request: the free service reported a charge.",
                "J’ai arrêté la demande : le service gratuit a signalé un coût.")
            text == MemorySwitch.REVOKED -> pick(
                "أوقفتُ الجواب لأن الذاكرة أُطفئت أو تغيّرت أثناء كتابته. أعد الإرسال.",
                "I stopped the answer because memory was switched off or changed while it was being " +
                    "written. Send it again.",
                "J’ai arrêté la réponse car la mémoire a été coupée ou modifiée pendant la " +
                    "rédaction. Renvoyez la demande.")
            changed(text) -> pick(
                "تغيّر النموذج أو إعداداته أثناء الطلب، فتوقفت. أعد الإرسال.",
                "The model or its settings changed during the request, so I stopped. Send it again.",
                "Le modèle ou ses réglages ont changé pendant la demande ; j’ai arrêté. Renvoyez-la.")
            text.startsWith("Provider ") || text.startsWith("This provider ") || code.matches(text.trim()) -> pick(
                "تعذّر إكمال الطلب مع النموذج المختار، ولم يُنفَّذ أي إجراء إضافي. أعد المحاولة أو اختر نموذجاً آخر.",
                "The request could not be completed with the chosen model, and nothing further was " +
                    "done. Try again or choose another model.",
                "La demande n’a pas pu aboutir avec le modèle choisi, et rien de plus n’a été fait. " +
                    "Réessayez ou choisissez un autre modèle.")
            else -> text
        }
    }

    /** An answer that was held back: he reads why, not the check's code. */
    fun notShown(reason: String, language: String): String = when {
        "response_truncated" in reason -> when (language) {
            "ar" -> "وصل الرد مقطوعاً قبل نهايته، فلم أعرضه. أعد السؤال أو اطلب جواباً أقصر."
            "fr" -> "La réponse est arrivée incomplète, je ne l’ai pas affichée. Reposez la question " +
                "ou demandez plus court."
            else -> "The reply arrived cut short, so I did not show it. Ask again, or ask for a shorter answer."
        }
        "json_parse_failed" in reason -> when (language) {
            "ar" -> "وصل الرد بشكل لا يُقرأ، فلم أعرضه. أعد السؤال."
            "fr" -> "La réponse est arrivée illisible, je ne l’ai pas affichée. Reposez la question."
            else -> "The reply arrived in a form that cannot be read, so I did not show it. Ask again."
        }
        else -> when (language) {
            "ar" -> "لم أجد في المصادر التي قرأتها ما يثبت الجواب، فلم أعرضه. أعد السؤال أو حدّد مصدراً."
            "fr" -> "Les sources lues ne prouvent pas la réponse, je ne l’ai pas affichée. Reposez " +
                "la question ou indiquez une source."
            else -> "The sources I read do not prove the answer, so I did not show it. Ask again or name a source."
        }
    }

    private fun changed(text: String) =
        text.startsWith("Provider changed") || text.startsWith("The main mind was changed")
}
