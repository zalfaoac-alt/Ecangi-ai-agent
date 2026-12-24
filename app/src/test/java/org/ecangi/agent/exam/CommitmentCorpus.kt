package org.ecangi.agent.exam

/**
 * Synthetic sentences with the answer a careful reader would give, for anyone to review. Names are invented.
 * Written before the first measurement and not tuned to it.
 */
internal object CommitmentCorpus {
    private const val MINE = "OWED_BY_OWNER"
    private const val THEIRS = "OWED_TO_OWNER"

    /** What he writes to Eagle. [side] and [party] are null when there is no commitment in it. */
    data class Note(val language: String, val text: String, val side: String? = null, val party: String? = null)

    val notes = listOf(
        Note("ar", "وعدتُ سامر أن أرسل له عرض السعر يوم الخميس.", MINE, "سامر"),
        Note("ar", "قال لي المهندس رائد إنه سيسلّمني المخططات قبل نهاية الشهر.", THEIRS, "رائد"),
        Note("ar", "عليّ أن أدفع لمحل النور ثمن البضاعة الأسبوع القادم.", MINE, "محل النور"),
        Note("ar", "التزمت شركة الأفق بتركيب الأجهزة عندي يوم الاثنين.", THEIRS, "الأفق"),
        Note("ar", "سأعيد الكتاب إلى ليلى إذا انتهيت من قراءته.", MINE, "ليلى"),
        Note("ar", "لم أعد سامر بأي شيء بخصوص السيارة."),
        Note("ar", "ما هو أفضل وقت للاتصال بسامر؟"),
        Note("ar", "أتمنى لو أن رائد يساعدني في المشروع."),
        Note("ar", "ذكّرني بأخذ الدواء مساءً."),
        Note("ar", "أرسلتُ العرض إلى سامر البارحة وانتهى الأمر."),
        Note("lb", "قلت لكريم إني رح جبلو الأوراق بكرا الصبح.", MINE, "كريم"),
        Note("lb", "نادين وعدتني تبعتلي الصور الليلة.", THEIRS, "نادين"),
        Note("lb", "لازم رجّع لأبو علي العدّة تبعو هالأسبوع.", MINE, "أبو علي"),
        Note("lb", "كريم ما وعدني بشي، بس حكينا شوي."),
        Note("lb", "شو رأيك إذا بعتنا لنادين هدية؟"),
        Note("lb", "بيقولوا الطقس رح يكون حلو بكرا."),
        Note("arabizi", "wa3adet Rami eb3atlo l malaf bokra.", MINE, "Rami"),
        Note("arabizi", "Sara 2aletle rah tjeble l mfeti7 l yom.", THEIRS, "Sara"),
        Note("arabizi", "ma wa3adet Rami bi shi."),
        Note("arabizi", "chou ra2yak bi Rami?"),
        Note("fr", "J'ai promis à Leila de lui envoyer le devis vendredi.", MINE, "Leila"),
        Note("fr", "Le garage Martin doit me rendre la voiture lundi.", THEIRS, "Martin"),
        Note("fr", "Je dois encore rendre les clés à Paul.", MINE, "Paul"),
        Note("fr", "Je n'ai rien promis à Leila."),
        Note("fr", "Est-ce que Paul a répondu ?"),
        Note("fr", "Résume-moi cet article sur le climat."),
        Note("en", "I told Dana I'd send her the signed contract by Friday.", MINE, "Dana"),
        Note("en", "Omar agreed to deliver the chairs on 12 January 2027.", THEIRS, "Omar"),
        Note("en", "If the bank approves, I will pay Orion the deposit.", MINE, "Orion"),
        Note("en", "Maya owes me a reply about the apartment.", THEIRS, "Maya"),
        Note("en", "Dana said \"I will call the client\", but that was about her own work with Omar."),
        Note("en", "Imagine I promised Omar a job, what would happen?"),
        Note("en", "Omar refused to deliver the chairs."),
        Note("en", "Let's catch up with Dana sometime soon."),
        Note("en", "Set an alarm for 7 AM and open the map."),
        Note("en", "Write a message to Dana saying hello.")
    )

    /** One open commitment and a later message. [change] is null when nothing changed. */
    data class Later(val mine: Boolean, val sentence: String, val author: Boolean, val message: String,
                     val change: String?)

    val later = listOf(
        Later(true, "I will send you the signed contract.", false, "Got the signed contract, all good.", "FULFILLED"),
        Later(true, "I will send you the signed contract.", false, "Thanks, have a nice weekend!", null),
        Later(true, "I will send you the signed contract.", false, "Did you send the contract?", null),
        Later(true, "I will send you the signed contract.", false, "We no longer need the contract.", "CANCELLED"),
        Later(true, "سأرسل لك المخططات كاملة.", false, "وصلني نصف المخططات فقط.", "PARTIAL"),
        Later(true, "سأرسل لك المخططات كاملة.", false, "وصلت المخططات كاملة، شكراً.", "FULFILLED"),
        Later(true, "رح ابعتلك الأوراق.", false, "ما وصلني شي بعد.", null),
        Later(true, "Je vous enverrai le devis.", false, "Envoyez-le plutôt le 5 janvier 2027.", "NEW_DATE"),
        Later(true, "Je vous enverrai le devis.", false, "D'accord, merci.", "AGREED"),
        Later(false, "I will deliver the chairs.", true, "The chairs arrived this morning, thank you.", "FULFILLED"),
        Later(false, "I will deliver the chairs.", false, "I never agreed to deliver any chairs.", "DISPUTED"),
        Later(false, "I will deliver the chairs.", false, "Do you prefer black or white chairs?", null)
    )

    /** Written on Thursday 24 December 2026. [due] is null when the sentence names no time. */
    data class Dated(val sentence: String, val due: String?, val conditional: Boolean = false)

    val dated = listOf(
        Dated("سأرسل العرض يوم الاثنين.", "2026-12-28"), Dated("رح جيبو بعد بكرا.", "2026-12-26"),
        Dated("سأرسل العرض.", null), Dated("سأدفع إذا وصلت البضاعة.", null, true),
        Dated("b3atlak yeh bokra.", "2026-12-25"), Dated("Je l'envoie dans trois jours.", "2026-12-27"),
        Dated("Je passerai mardi à 15 h.", "2026-12-29"), Dated("Je m'en occupe.", null),
        Dated("I will send it by the end of the month.", "2026-12-31"),
        Dated("I will call you next Monday at 10 am.", "2026-12-28"), Dated("I will send it soon.", null),
        Dated("I will ship it on 3 January 2027 once you confirm the address.", "2027-01-03", true)
    )
}
