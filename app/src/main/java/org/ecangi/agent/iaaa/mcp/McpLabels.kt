package org.ecangi.agent.iaaa.mcp

/** Plain-language text for the tools screen, in English (base), Arabic and French. */
internal object McpLabels {
    private class T(val en: String, val ar: String, val fr: String)

    private val CODES = mapOf(
        "AUTH" to T("this server needs a sign-in, which Eagle does not support here yet",
            "هذا الخادم يطلب تسجيل دخول، وإيجل لا يدعمه هنا بعد",
                "ce serveur demande une connexion, non prise en charge ici"),
        "SESSION_ENDED" to T("the server ended the session; ask again and Eagle opens a new one",
            "أنهى الخادم الجلسة؛ أعد الطلب ليفتح إيجل جلسة جديدة",
            "le serveur a terminé la session; redemandez et Eagle en ouvre une nouvelle"),
        "BAD_URL" to T("the address must be a plain https link without a query part",
            "يجب أن يكون العنوان رابط https عاديًا بلا جزء استعلام",
                "l'adresse doit être un lien https simple, sans requête"),
        "ALREADY_ADDED" to T("this server is already in the list", "هذا الخادم موجود في القائمة",
            "ce serveur est déjà dans la liste"),
        "TOO_MANY_SERVERS" to T("the list is full", "القائمة ممتلئة", "la liste est pleine"),
        "UNSUPPORTED_VERSION" to T("the server uses a protocol version Eagle does not know",
            "الخادم يستعمل إصدار بروتوكول لا يعرفه إيجل", "le serveur utilise une version de protocole inconnue"),
        "NO_TOOLS" to T("the server offers no tools", "الخادم لا يقدّم أدوات", "le serveur n'offre aucun outil"),
        "NETWORK" to T("could not reach the server", "تعذّر الوصول إلى الخادم", "serveur injoignable"),
        "RATE_LIMITED" to T("the server asked Eagle to slow down", "طلب الخادم من إيجل التمهّل",
            "le serveur demande de ralentir"),
        "FIXTURE_INVALID" to T("the test is not valid: the expected text must be 4+ characters " +
            "and not appear in the question or tool text",
            "الاختبار غير صالح: النص المتوقع 4 أحرف فأكثر ولا يرد في السؤال أو وصف الأداة",
            "test invalide : le texte attendu doit avoir 4 caractères ou plus " +
                "et ne pas figurer dans la question ni la description"),
        "NOT_READ_ONLY" to T("only tools that say they are read-only can have a test",
            "الاختبار للأدوات التي تعلن أنها للقراءة فقط",
                "seuls les outils déclarés en lecture seule peuvent être testés"),
        "UNKNOWN_TOOL" to T("the server has no tool with this name; check the server first",
            "لا توجد أداة بهذا الاسم؛ افحص الخادم أولًا", "aucun outil de ce nom; vérifiez d'abord le serveur"),
        "OUTCOME_UNKNOWN" to T("the result of the last call is unknown; look at the other end before repeating",
            "نتيجة آخر استدعاء مجهولة؛ تحقّق من الطرف الآخر قبل التكرار",
            "le résultat du dernier appel est inconnu; vérifiez de l'autre côté avant de répéter"),
        "OUTCOME_UNKNOWN_DO_NOT_REPEAT" to T("this exact call was sent, result unknown: not repeated",
            "أُرسل هذا الاستدعاء نفسه ونتيجته مجهولة، فلن يُكرَّر",
                "cet appel exact a été envoyé, résultat inconnu: il n'est pas répété"),
        "STOPPED" to T("Eagle was stopped or the module is off, so nothing was sent",
            "أُوقف إيجل أو الوحدة مغلقة، فلم يُرسل شيء",
                "Eagle est arrêté ou le module est désactivé: rien n'a été envoyé"),
        "INVALID_ARGUMENTS" to T("the input does not match what the tool asks for, so nothing was sent",
            "المدخلات لا تطابق ما تطلبه الأداة، فلم يُرسل شيء",
                "les données ne correspondent pas à l'outil: rien n'a été envoyé"),
        "SCHEMA_UNAVAILABLE" to T("the tool's input description cannot be checked, so it is not used",
            "لا يمكن فحص وصف مدخلات الأداة، فلا تُستعمل",
                "la description des entrées de l'outil n'est pas vérifiable: outil non utilisé"),
        "COST_NOT_FREE" to T("tests run only on servers the owner marked as free",
            "تُجرى الاختبارات على الخوادم التي علّمتها مجانية فقط",
                "les tests ne tournent que sur les serveurs marqués gratuits"),
        "NONE_PASSED" to T("no test passed", "لم ينجح أي اختبار", "aucun test n'a réussi"),
        "PARTIAL_PASSED" to T("only some tests passed; the tool stays unproven",
            "نجح بعض الاختبارات فقط؛ تبقى الأداة غير مثبتة",
            "seuls certains tests ont réussi; l'outil reste non prouvé"),
        "STORE_UNAVAILABLE" to T("Eagle could not save its record, so nothing was sent",
            "تعذّر حفظ السجل، فلم يُرسل شيء", "enregistrement impossible: rien n'a été envoyé"),
        "UNRESOLVED_LIMIT" to T("too many calls with unknown results; clear them after checking the other end",
            "استدعاءات مجهولة النتيجة كثيرة؛ امسحها بعد التحقق من الطرف الآخر",
            "trop d'appels au résultat inconnu; effacez-les après vérification"),
        "MALFORMED" to T("the server's answer was not valid", "ردّ الخادم غير صالح", "réponse du serveur invalide"))

    private fun pick(t: T, lang: String) = when (lang) { "ar" -> t.ar; "fr" -> t.fr; else -> t.en }

    fun summary(green: Int, yellow: Int, red: Int, lang: String): String = when (lang) {
        "ar" -> "أخضر $green · أصفر $yellow · أحمر $red"
        "fr" -> "vert $green · jaune $yellow · rouge $red"
        else -> "green $green · yellow $yellow · red $red"
    }

    fun summary(green: Int, yellow: Int, red: Int, arabic: Boolean) = summary(green, yellow, red,
        if (arabic) "ar" else "en")

    fun error(code: String?, arabic: Boolean): String? = error(code, if (arabic) "ar" else "en")

    fun error(code: String?, lang: String): String? {
        if (code == null) return null
        CODES[code]?.let { return pick(it, lang) }
        if (code.startsWith("HTTP_")) {
            val n = code.removePrefix("HTTP_")
            return when (lang) { "ar" -> "ردّ الخادم بخطأ ($n)"; "fr" -> "le serveur a répondu par une erreur ($n)"
                else -> "the server answered with an error ($n)" }
        }
        return when (lang) { "ar" -> "فشل الفحص ($code)"; "fr" -> "la vérification a échoué ($code)"; else ->
            "the check failed ($code)" }
    }
}
