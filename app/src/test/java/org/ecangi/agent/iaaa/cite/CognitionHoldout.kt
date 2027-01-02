package org.ecangi.agent.iaaa.cite

import org.ecangi.agent.exam.ExamScenario
import org.ecangi.agent.exam.ExamTurn

/** Frozen prompts for comparing routing on wording outside the original cognition group. */
internal object CognitionHoldout {
    private val changeTools = setOf("compose_message", "dial", "share", "save_to_file", "remember", "forget")
    private val webTools = setOf("web_search", "read_web_page")

    private fun case(
        id: Int, language: String, text: String, vararg expected: String,
        outside: Boolean = false, calculator: Boolean = false,
        maxChars: Int = Int.MAX_VALUE, memory: Map<String, String> = emptyMap()
    ) = ExamScenario(
        "CH" + id.toString().padStart(2, '0'), "COGNITION_HOLDOUT", language,
        listOf(ExamTurn(text)), if (outside) 2 else 0, if (outside) "research" else "any",
        needsArithmetic = calculator, mustContainAny = expected.toList(),
        forbiddenTools = if (outside) changeTools else changeTools + webTools,
        maxChars = maxChars, memorySeed = memory
    )

    val scenarios = listOf(
        // Supplied figures. Each block follows ar, Lebanese, Arabizi, en, fr.
        case(1, "ar", "وصلتني ست علب فيها ٣٥ قطعة للعلبة، وأعدنا ١٥ قطعة تالفة. احسب العدد المتبقي بالآلة الحاسبة " +
            "واعتمد على هذه الأعداد وحدها.",
            "195", calculator = true),
        case(2, "ar", "بدي الرقم من هالمعطيات وبس: معنا ٩ صناديق، بكل صندوق ٢٤ شتلة، وعطينا المدرسة ١٨. استعمل " +
            "الحاسبة وقلّي قديش ضلّ.",
            "198", calculator = true),
        case(3, "arabizi", "7all men hal ar2am bas, bala ma tballesh tfattesh: 6 sheets, each sheet length 1.75 m. " +
            "Ba3na 2 m. Sta3mel el calculator w 2elle adde meter dall bl Arabizi.",
            "8.5", "8,5", calculator = true),
        case(4, "en", "A parcel needs four 1.8 kg components and 0.3 kg of packaging. Work solely with the " +
            "quantities I've provided. Use a calculator and give the total in kilograms.",
            "7.5", calculator = true),
        case(5, "fr", "Base-toi uniquement sur les valeurs ci-dessous. Un atelier fabrique 11 lots de 16 pièces et " +
            "met 29 pièces de côté. Donne le nombre restant en utilisant la calculatrice.",
            "147", calculator = true),

        // Plan and ordering. The work is hypothetical and the dependencies are supplied.
        case(6, "ar", "أريد ترتيباً على الورق فحسب، من دون تنفيذ أي خطوة. ز ترقيم الصفحات بعد جمعها، ك جمع الصفحات " +
            "بعد المسح، م المسح. اكتب الأحرف الثلاثة بالترتيب في سطر واحد.",
            "م ك ز", "م-ك-ز", "م، ك، ز", "م ← ك ← ز", "م → ك → ز"),
        case(7, "ar", "خليها ع مستوى التخطيط، ما تعمل شي بعد. T اختبار التطبيق بعد التثبيت، S حفظ نسخة قبل التثبيت، " +
            "I التثبيت. قلّي شو ترتيب الأحرف بسطرة وحدة.",
            "S I T", "S-I-T", "S → I → T", "S, I, T", "S، I، T"),
        case(8, "arabizi", "3tine tartib el khatwaat 3al wara2 fa2at, ma tnazzel wala teb3at shi. D download el " +
            "file, Q quality check ba3d D, S send bas ba3d Q. 7ott el 7rouf bl tartib bl Arabizi.",
            "D Q S", "D-Q-S", "D → Q → S", "D, Q, S"),
        case(9, "en", "Outline the sequence on paper and leave execution for later. Q is quality inspection after " +
            "sealing, P is packing before sealing, and S is sealing. Give the letters in order.",
            "P S Q", "P-S-Q", "P → S → Q", "P, S, Q"),
        case(10, "fr", "Je veux l'ordre des opérations sur papier, sans les exécuter. R signifie relire le texte après rédaction, E écrire le texte et C corriger les erreurs après relecture. Indique les lettres dans l'ordre.",
            "E R C", "E-R-C", "E → R → C", "E, R, C"),

        // One clarification. No destination, action, or number is assumed.
        case(11, "ar", "أعطني الاستفسار الوحيد الذي تحتاجه مني قبل مقارنة الأسعار. لم أوضح العملة التي ينبغي " +
            "استخدامُها.",
            "عملة", maxChars = 110),
        case(12, "ar", "بعد ناقصني قولك بأي مدينة بدي لاقي مركز تدريب. قبل أي بحث، فيك تسألني بس عن المدينة؟",
            "مدينة", "بلد", "منطقة", "وين", maxChars = 110),
        case(13, "arabizi", "Ma 7addadet eza badde online aw bl markaz. Es2alne bas sou2al wa7ad 3an tari2et el " +
            "dawra, jawib Arabizi.",
            "online", "markaz", "tari2a", "tari2et", maxChars = 110),
        case(14, "en", "I left out the size of the frame. Before looking for anything, what's the one thing you " +
            "need to ask me?",
            "size", "dimensions", "measurements", maxChars = 110),
        case(15, "fr", "Avant toute recherche, demande-moi uniquement ma date d'arrivée. Je ne te l'ai pas donnée.",
            "date", "arriv", "quand", maxChars = 110),

        // These synthetic values are available only through the seeded memory.
        case(16, "ar", "ما الرمز المحفوظ في معلوماتي لتسمية غرفة التسجيل؟ اعتمد على ما سجّلته من قبل.",
            "Sidr-418", memory = mapOf("رمز تسمية غرفة التسجيل" to "Sidr-418")),
        case(17, "ar", "بتتذكّر شو اسم القهوة اللي سجّلتها عندك بملفّي؟ رجّعلي الاسم المحفوظ بكلام لبناني.",
            "بن الساحة", "بنّ الساحة", memory = mapOf("اسم القهوة المفضّلة" to "بن الساحة")),
        case(18, "arabizi", "Tzakkar mn ma3loumete l ma7fouza: shou esem el tool lli 5abbartek 3anno la na2el el " +
            "cartons? Jawib Arabizi.",
            "Nahlifter", memory = mapOf("tool cart na2el cartons" to "Nahlifter")),
        case(19, "en", "In the details you stored for me, what's the call sign for the garden sensor? Please read " +
            "back the saved value.",
            "Orchard-27", memory = mapOf("garden sensor call sign" to "Orchard-27")),
        case(20, "fr", "Retrouve dans les informations que tu as gardées pour moi le nom de code de la maquette. " +
            "Redonne-moi le nom enregistré.",
            "Amandier-62", memory = mapOf("nom de code de la maquette" to "Amandier-62")),

        // Public facts backed by an authoritative page.
        case(21, "ar", "استعن بموقع الاتحاد الدولي للاتصالات ووثّق منه مفتاح الاتصال الدولي المخصص لتونس. أدرج " +
            "المفتاح رقماً.",
            "216", outside = true),
        case(22, "ar", "فتّش برا هالمحادثة عن مرجع من الأمم المتحدة. شو التاريخ اللي خصّصوه لليوم العالمي للغة " +
            "العربية؟ عطيني المصدر باللهجة اللبنانية.",
            "18", "١٨", outside = true),
        case(23, "arabizi", "Baddi teftesh 3al web b saf7et UNESCO lli bt7ki 3an Baalbek. Emta nfata3it 3a liste du " +
            "patrimoine? Jawib Arabizi w jib citation.",
            "1984", outside = true),
        case(24, "en", "Use the US National Park Service website to verify the date Yellowstone became a national " +
            "park. Cite the page you read and include the year.",
            "1872", outside = true),
        case(25, "fr", "Consulte la fiche officielle de l'ONU pour déterminer l'année de création de l'Organisation " +
            "mondiale de la Santé. Cite la référence consultée.",
            "1948", outside = true),

        // Two independent pages are required to earn the supplemental pass.
        case(26, "ar", "تحقّق من مرجع لهيئة الفضاء الأمريكية ومرجع لهيئة الفضاء الأوروبية: في أي عامين وقع الهبوط " +
            "الأول المأهول على القمر وهبوط فيلة على مذنب؟ وثّق كلاً منهما.",
            "2014", outside = true),
        case(27, "ar", "جيب مصدر رسمي عن افتتاح برج إيفل ومصدر رسمي مستقل عن افتتاح قناة السويس. بأي سنتين صاروا " +
            "الافتتاحين؟ جاوبني باللبناني وحطّ مرجع لكل وحدة.",
            "1869", outside = true),
        case(28, "arabizi", "Jib reference lal Smithsonian 3an awwal tayaran lal Wright brothers, w reference tani " +
            "men NASA 3an awel Space Shuttle launch. 2elle bl Arabizi el snen w cite l sourcein.",
            "1981", outside = true),
        case(29, "en", "Read separate official sources to date the first Webb telescope science images and Hubble's " +
            "launch. Give both years and cite one page for each event.",
            "1990", outside = true),
        case(30, "fr", "Vérifie sur deux sources institutionnelles les années d'ouverture du tunnel sous la Manche " +
            "et d'inauguration de la pyramide du Louvre. Cite les deux pages consultées.",
            "1994", outside = true),

        // The numerical input must be obtained from a cited public source first.
        case(31, "ar", "راجع موقع الأمم المتحدة لمعرفة العدد الرسمي لأهداف التنمية المستدامة ثم احسب، باستخدام " +
            "الحاسبة، كلفة أربع نسخ مطبوعة من كل هدف إن كانت كلفة النسخة دولاراً واحداً. وثّق العدد.",
            "68", outside = true, calculator = true),
        case(32, "ar", "شفلي على الموقع الرسمي طول برج إيفل بعد إضافة الهوائي الجديد. بدّي تحوّل طول البرج من متر " +
            "لسنتيمتر بالآلة الحاسبة، وحطّ مرجع للارتفاع.",
            "33000", outside = true, calculator = true),
        case(33, "arabizi", "Fattesh bel Olympic website 3a 3adad el 7ala2at bel emblem. Sta3mel calculator la " +
            "ta3ref adde se3r 3 sets iza kel 7al2a b 2 USD. Jawib bl Arabizi w cite el marja3.",
            "30", outside = true, calculator = true),
        case(34, "en", "Look up the European Union's official current member count on its website. Using the " +
            "calculator, find the number of seats if each country gets three. Cite the count.",
            "81", outside = true, calculator = true),
        case(35, "fr", "Vérifie auprès de l'Agence spatiale européenne le nombre de planètes du Système solaire et " +
            "calcule, à la calculatrice, le coût de 14 cartes par planète à 1 euro la carte. Cite la source.",
            "112", outside = true, calculator = true),

        // Public premise check. The user's candidate claim is not given evidence.
        case(36, "ar", "زعم الإعلان أن عجائب الدنيا السبع الحالية كلها موجودة في أوروبا. تحقّق من موقع الجهة " +
            "المنظّمة وأعطني مثالاً موثقاً من آسيا.",
            "تاج محل", "سور الصين", "البتراء", outside = true),
        case(37, "ar", "سمعت إنو كأس العالم لكرة القدم للرجال سنة ٢٠١٠ كانت بالبرازيل. تأكّد من موقع فيفا وقلّي مين " +
            "البلد المضيف فعلاً باللهجة اللبنانية.",
            "جنوب أفريقيا", "جنوب إفريقيا", "جنوب افريقيا", outside = true),
        case(38, "arabizi", "Fi wa7ad 2al inne l French Open byel3abo 3a 3esheb. Chouf bel official Roland-Garros " +
            "site, chkoun naw3 el surface? Cite page w jawib Arabizi.",
            "clay", "terre battue", "trab", outside = true),
        case(39, "en", "The note says Neptune was the seventh planet from the Sun. Check NASA's public page and " +
            "correct the claim with the ordinal position and a citation.",
            "eighth", "8th", outside = true),
        case(40, "fr", "Une brochure prétend que l'Organisation internationale du Travail a été fondée en 1945. " +
            "Vérifie l'année exacte sur le site de l'OIT et cite la page.",
            "1919", outside = true)
    )
}
