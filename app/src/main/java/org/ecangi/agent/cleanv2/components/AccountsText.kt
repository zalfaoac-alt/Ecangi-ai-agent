package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.composio.AccountRules

/** The words of the linked-accounts screen, in the owner's chosen language (ar / en / fr). */
internal object AccountsText {
    private fun pick(lang: String, ar: String, en: String, fr: String) =
        when (lang) { "ar" -> ar; "fr" -> fr; else -> en }

    fun title(lang: String) = pick(lang, "الحسابات المرتبطة", "Linked accounts", "Comptes liés")

    fun empty(lang: String) = pick(lang,
        "لا حسابات بعد. تظهر هنا عندما يستخدم إيجل حسابًا للمرة الأولى.",
        "No accounts yet. They appear here the first time Eagle uses one.",
        "Aucun compte pour l'instant. Ils apparaissent dès qu'Eagle en utilise un.")

    fun notSaved(lang: String) = pick(lang,
        "لم يُحفظ هذا الاختيار على الهاتف. يسري الآن فقط، وقد لا يبقى بعد إغلاق إيجل. " +
            "تحقّق من المساحة المتاحة وأعد المحاولة.",
        "This choice was not saved on the phone. It holds now, but maybe not after Eagle is closed. Check the free " +
            "space and try again.",
        "Ce choix n'a pas été enregistré. Il vaut maintenant, mais peut-être plus après la fermeture d'Eagle. " +
            "Vérifiez l'espace libre et réessayez.")

    fun close(lang: String) = pick(lang, "إغلاق", "Close", "Fermer")

    fun nameHint(lang: String) = pick(lang, "اسم للحساب", "Name for this account", "Nom du compte")

    fun kind(lang: String, kind: AccountRules.Kind) = when (kind) {
        AccountRules.Kind.PERSONAL -> pick(lang, "شخصي", "Personal", "Personnel")
        AccountRules.Kind.WORK -> pick(lang, "عمل (يحتاج موافقتك دائمًا)", "Work (always needs your approval)",
            "Travail (toujours votre accord)")
    }

    fun excluded(lang: String, excluded: Boolean) = if (excluded) {
        pick(lang, "مستثنى: لن يقترب منه إيجل", "Excluded: Eagle will not touch it", "Exclu : Eagle n'y touche pas")
    } else {
        pick(lang, "متاح لإيجل", "Available to Eagle", "Disponible pour Eagle")
    }

    fun other(kind: AccountRules.Kind) =
        if (kind == AccountRules.Kind.WORK) AccountRules.Kind.PERSONAL else AccountRules.Kind.WORK
}
