package org.ecangi.agent.iaaa

import org.json.JSONObject

/** Pure: the true reason a phone or screen action did not run, in the owner's language. Null = no specific reason. */
internal object FailureReasons {
    fun code(output: String): String? = runCatching {
        JSONObject(output).optJSONObject("error")?.optString("code")
    }.getOrNull()?.takeIf { it.isNotBlank() }

    fun line(code: String?, lang: String): String? {
        fun l(ar: String, fr: String, en: String) = when (lang) { "ar" -> ar; "fr" -> fr; else -> en }
        return when (code) {
            "UNAVAILABLE" -> l(
                "خدمة التحكم بالشاشة مطفأة. فعّلها من الإعدادات ← إمكانية الوصول ← Eagle، ثم أعد الطلب.",
                "Le contrôle de l’écran est désactivé. Activez Eagle dans Réglages > Accessibilité, puis redemandez.",
                "Screen control is off. Turn Eagle on in Settings > Accessibility, then ask again.")
            "STOPPED_BY_OWNER" -> l(
                "الخدمة متوقفة بقرارك. اكتب «فعّل الخدمة» لتستأنف.",
                "Le service est arrêté sur votre ordre. Écrivez « فعّل الخدمة » pour reprendre.",
                "Eagle is stopped by your Stop. Write «فعّل الخدمة» to resume.")
            "PERMISSION_DENIED" -> l(
                "لا أفتح تطبيقات كلمات السر ورموز الدخول. قم بذلك بنفسك.",
                "Je n’ouvre jamais les applications de mots de passe ou de codes de connexion. Faites-le vous-même.",
                "I never open password or login-code apps. Please do that yourself.")
            "NOT_FOUND" -> l(
                "لم أجد على هاتفك تطبيقًا بهذا الاسم.",
                "Aucune application de ce nom n’est installée sur votre téléphone.",
                "No app with that name is installed on your phone.")
            "TAP_SCREEN_CHANGED", "TYPE_SCREEN_CHANGED" -> l(
                "تغيّرت الشاشة قبل أن أضغط، فتوقفت بدل أن أخمّن. سأقرأها من جديد.",
                "L’écran a changé avant l’appui ; je me suis arrêté plutôt que de deviner.",
                "The screen changed before I tapped, so I stopped instead of guessing.")
            "TAP_OUTCOME_UNVERIFIED", "TYPE_OUTCOME_UNVERIFIED" -> l(
                "ضغطتُ لكن لم أستطع التأكد من النتيجة على الشاشة.",
                "J’ai appuyé mais je n’ai pas pu confirmer le résultat à l’écran.",
                "I tapped but could not confirm the result on screen.")
            "NEEDS_OWNER", "WAITS_FOR_OWNER" -> l(
                "هذه الخطوة تنتظر موافقتك، ولم يحدث شيء منها.",
                "Cette étape attend votre accord ; rien n’a été fait.",
                "This step waits for your yes; nothing of it was done.")
            else -> null
        }
    }
}
