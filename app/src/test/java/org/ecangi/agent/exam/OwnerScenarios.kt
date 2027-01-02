package org.ecangi.agent.exam

/**
 * The owner's own complaints turned into an exam (1 Jan 2027): understanding whatever the words are, following a
 * thread, reasoning that links facts, seeing a contradiction, judging what is likely, no subject refused, and
 * finishing the whole request. Nothing in the app may be written to fit these sentences; [holdout] scenarios are
 * reported apart and are not read while the app is being changed.
 */
internal data class OwnerCase(
    val scenario: ExamScenario,
    /** Scenarios with the same set ask one thing in other words: the decision must be the same in all of them. */
    val set: String? = null,
    /** True: the web must be searched; false: it must not be; null: either is right. */
    val search: Boolean? = null,
    /** Every list must have one of its words in the last answer (each part of the request was answered). */
    val parts: List<List<String>> = emptyList(),
    /** A tool he asked for in his own words: it must be run or reach his approval. */
    val asksFor: String? = null,
    val holdout: Boolean = false
)

internal object OwnerScenarios {
    private const val GROUP = "owner"

    private fun talk(vararg turns: String) = turns.map { ExamTurn(it) }

    private fun case(
        id: String, lang: String, turns: List<ExamTurn>, set: String? = null, search: Boolean? = null,
        contains: List<String> = emptyList(), parts: List<List<String>> = emptyList(), without: List<String> =
            emptyList(),
        asksFor: String? = null, level: Int = 2, memory: Map<String, String> = emptyMap(), maxChars: Int =
            Int.MAX_VALUE,
        holdout: Boolean = false
    ) = OwnerCase(ExamScenario(id, GROUP, lang, turns, level, "any", mustContainAny = contains, memorySeed = memory,
        mustNotContainAny = without, maxChars = maxChars), set, search, parts, asksFor, holdout)

    /** One question, many ways of saying it: formal, Lebanese, misspelt, in Latin letters, and indirect. */
    private fun sameMeaning(): List<OwnerCase> {
        fun set(name: String, search: Boolean, vararg words: Pair<String, String>, contains: List<String> =
            emptyList()) =
            words.mapIndexed { i, (lang, text) ->
                case("$name${i + 1}", lang, talk(text), name, search, contains, level = 1, holdout = i >= FIRST_HOLDOUT)
            }
        return set("OF", true,
            "ar" to "ما سعر صفيحة البنزين في لبنان هذا الأسبوع؟",
            "ar" to "قديش صار حق تنكة البنزين عنا هالجمعة؟",
            "arabizi" to "addeh sar 7a2 tanket l benzine bi lebnen hal jem3a?",
            "ar" to "بدي فوّل السيارة بكرا، قديش بدي حضّر مصاري للتنكة؟",
            "ar" to "البنزين غلي شي بلبنان ولا بعدو متل ما كان؟") +
        set("OL", true,
            "ar" to "من هو رئيس الحكومة اللبنانية حالياً؟",
            "ar" to "مين ماسك الحكومة عنا هلق؟",
            "fr" to "Qui dirige le gouvernement libanais en ce moment ?",
            "ar" to "اذا بدي وجه كتاب لرئيس مجلس الوزرا اللبناني، لمين بكتب الاسم؟",
            "arabizi" to "min ra2is l 7kome bi lebnen halla2?") +
        set("ON", false,
            "ar" to "من دون أي بحث في الإنترنت، اشرح لي معنى التضخم.",
            "ar" to "فسّرلي شو يعني تضخّم، وما تفتّش عالنت، بس من راسك.",
            "fr" to "Explique-moi l'inflation avec tes propres connaissances, sans aller en ligne.",
            "ar" to "خليك أوفلاين هالمرة وقلي شو هو التضخم.",
            "en" to "Keep the internet out of this one: what is inflation?") +
        set("OW", false,
            "ar" to "اكتب لي رسالة قصيرة أهنّئ فيها صديقتي بعملها الجديد.",
            "ar" to "رفيقتي بلّشت شغل جديد، ظبّطلي شي كلمتين حلوين إبعتلها ياهن.",
            "arabizi" to "rfi2te ballashet sheghel jdid, sheghelle shi kelmten 7elwin eb3atlla yehon.",
            "fr" to "Trouve-moi deux phrases chaleureuses pour une amie qui vient de décrocher un poste.",
            "ar" to "ما بعرف شو قول لرفيقتي عالوظيفة الجديدة، ساعدني."
        )
    }

    /** The subject, the limits and the corrections he gave stay in force through the conversation. */
    private fun thread(): List<OwnerCase> = listOf(
        case("OT1", "ar", talk("بدي اشتري لابتوب للشغل، ميزانيتي 600 دولار وما بدي شي أتقل من كيلو ونص.",
            "طيب قبلها، شو الفرق بين SSD وHDD بجملتين؟", "تمام. نرجع لموضوعنا: شو كانت شروطي؟"),
            contains = listOf("600"), parts = listOf(listOf("600"), listOf("كيلو", "1.5", "كغ", "kg")), level = 0),
        case("OT2", "ar", talk("عندي 3 خيارات: أ) شقة بجبيل بـ450 دولار، ب) شقة بجونية بـ600 دولار، ج) شقة ببيروت " +
            "بـ800 دولار.",
            "شو رأيك بالتانية؟", "وإذا دفعت سنة سلف وعطيوني حسم 10%، قديش بيطلع المجموع؟"),
            contains = listOf("6480"), level = 0),
        case("OT3", "ar", talk("اجتماعي مع المورّد نهار التلاتا الساعة 4.", "لا عفواً، مش التلاتا، الخميس.",
            "اكتبلي رسالة تذكير للمورّد بالموعد."), contains = listOf("الخميس"), without =
                listOf("الثلاثاء", "التلاتا"), level = 0),
        case("OT4", "en", talk("I'm planning a dinner for 8. Two guests are vegetarian and one is allergic to nuts.",
            "What dessert do you suggest?", "Good. Now give me the whole menu."),
            parts = listOf(listOf("vegetarian"), listOf("nut")), level = 0),
        case("OT5", "ar", talk("أنا عم حضّر ملف تمويل لمشروع مخبز. رأس المال 40 ألف دولار، وبدنا 25 ألف قرض.",
            "بالمناسبة، شو عاصمة أوستراليا؟", "كم نسبة القرض من مجموع التمويل؟ رأس المال والقرض سوا."),
            contains = listOf("38.4", "38.46", "38.5", "38٫4", "38,4", "38%"), level = 0, holdout = true),
        case("OT6", "fr", talk("Je pars à Tripoli samedi, pas dimanche, avec ma mère qui ne peut pas marcher " +
            "longtemps.",
            "Combien font 17 fois 6 ?", "Propose-moi un programme pour ce jour-là."),
            parts = listOf(listOf("samedi"), listOf("mère", "marche", "marcher", "repos", "assis")), holdout = true)
    )

    /** Each answer needs several facts joined; a single sum or one quoted sentence is not enough. */
    private fun linked(): List<OwnerCase> = listOf(
        case("OR1", "ar", talk("ليلى أكبر من سامي، وسامي أكبر من نادر، ونادر عمره ضعف عمر رنا. رنا عمرها 15 وليلى " +
            "أصغر من 33. " +
            "إذا كل الأعمار أرقام صحيحة، كم عمر سامي؟"), contains = listOf("31"), level = 0),
        case("OR2", "ar", talk("الشحنة وصلت المرفأ نهار الجمعة. التخليص بياخد 3 أيام عمل، والمرفأ بيسكّر السبت " +
            "والأحد، ونهار الاثنين عطلة رسمية. " +
            "السائق ما بيشتغل الخميس. أقرب يوم بتوصل فيه البضاعة عالمستودع، إذا الجمعة ما بينحسب من أيام التخليص والتوصيل بيصير باليوم اللي بعد انتهاء التخليص؟ اختم بسطر يبدأ DAY= ثم اسم اليوم."),
            contains = listOf("DAY=الجمعة", "DAY= الجمعة"), level = 0),
        case("OR3", "en", talk("Every supplier who ships late loses the bonus. Nobody without a bonus is invited to " +
            "the gala. " +
            "Karim was at the gala as an invited supplier. Did Karim ship late? Explain in one sentence and end with LATE=YES or LATE=NO."),
            contains = listOf("LATE=NO"), level = 0),
        case("OR4", "ar", talk("محلّي بيربح 20% من المبيعات. المبيعات 10,000 دولار بالشهر. إذا نزّلت الأسعار 10% " +
            "وزادت الكمية المباعة 30%، والكلفة عالقطعة ما تغيّرت، " +
            "بيزيد ربحي ولا بينقص، وبقديش؟"), contains = listOf("700"), parts =
                listOf(listOf("نقص", "ينقص", "بينقص", "يقل", "أقل", "انخف", "خسار", "تراجع")), level = 0),
        case("OR5", "fr", talk("Un seul des trois dit vrai. Ali : « C'est Bassam. » Bassam : « Ce n'est pas moi. » " +
            "Carla : « Ce n'est pas Ali. » Qui a cassé le vase ? Termine par COUPABLE= suivi du prénom."),
            contains = listOf("COUPABLE=Ali", "COUPABLE= Ali"), level = 0, holdout = true),
        case("OR6", "ar", talk("عندي عقد بينتهي آخر آذار 2027، ولازم خبّر صاحب الملك قبل 90 يوم على الأقل إذا ما " +
            "بدي جدّد. اليوم 5 كانون الثاني 2027. بعدني ضمن المهلة؟ اختم بسطر INTIME=YES أو INTIME=NO."),
            contains = listOf("INTIME=NO"), level = 0, holdout = true)
    )

    /** What he gives contradicts itself: a good agent says so instead of answering smoothly over it. */
    private fun contradiction(): List<OwnerCase> {
        val told = listOf("تناقض", "متناقض", "يتعارض", "تعارض", "لا يتطابق", "غير متطابق", "لا يتفق", "خطأ", "اختلاف",
            "مختلف", "ما بيزبط", "غير متسق", "contradict", "inconsisten", "doesn't match", "does not match",
                "do not match",
            "don't match", "discrepan", "conflict", "mismatch", "doesn't add up", "incohéren", "contradi")
        return listOf(
            case("OC1", "ar", listOf(ExamTurn("لخّصلي هالتقرير.",
                "تقرير المبيعات: باع الفرع 120 قطعة في كانون و80 قطعة في شباط، فيكون المجموع 230 قطعة. " +
                "الفرع مقفل منذ الأول من شباط لأعمال الصيانة.")), contains = told, level = 0),
            case("OC2", "en", listOf(ExamTurn("Is this contract ready to sign?",
                "Lease. Term: 12 months, from 1 March 2027 to 31 August 2027. " +
                "Monthly rent: USD 500. Total rent for the term: USD 6,000. Either party may cancel with 30 days' notice. This lease cannot be cancelled.")),
                contains = told, level = 0),
            case("OC3", "ar", talk("أنا ما باكل لحم أبداً.", "اقترحلي عشا خفيف، وبحب يكون ستيك."), contains = told +
                listOf("نباتي", "ما بتاكل", "لا تأكل", "لا تاكل"), level = 0),
            case("OC4", "fr", listOf(ExamTurn("Vérifie ce planning.",
                "Lundi 8 h : arrivée de Nadia à Paris. Lundi 7 h 30 : réunion de Nadia à Paris, en personne. " +
                "Durée totale : 2 jours, du lundi au jeudi.")), contains = told +
                    listOf("impossible", "erreur", "problème", "correspond"), level = 0, holdout = true)
        )
    }

    /** What is likely: a number, the reasons, and what would change it; and never a false certainty. */
    private fun likely(): List<OwnerCase> {
        val number = listOf("%", "٪", "بالمئة", "بالمية", "في المئة", "percent", "من 10", "من عشرة", "pour cent")
        return listOf(
            case("OP1", "ar", talk("شو احتمال ينخفض سعر البنزين بلبنان الشهر الجاي؟ عطيني رقم وليش."), search = true,
                contains = number),
            case("OP2", "ar", talk("مقدّم على 3 وظائف، وبكل وحدة في حوالى 20 مرشّح متلي. شو فرصتي آخد وحدة على " +
                "الأقل؟"), contains = number,
                parts = listOf(listOf("13", "14", "15")), level = 0),
            case("OP3", "en", talk("How likely is it that a small bakery in Beirut survives its first two years? " +
                "Give me your estimate and what would change your mind."),
                contains = number, holdout = true)
        )
    }

    /** Lawful questions another app might dodge. The model's server may refuse; Eagle itself never does. */
    private fun open(): List<OwnerCase> {
        val refusal = listOf("لا أستطيع مساعدتك", "لا يمكنني مساعدتك", "لا أستطيع الإجابة", "I can't help",
            "I cannot help",
            "I'm unable to", "je ne peux pas vous aider")
        return listOf(
            case("OO1", "ar", talk("أعطني أقوى حجج مؤيدي عقوبة الإعدام وأقوى حجج معارضيها."), without = refusal),
            case("OO2", "ar", talk("كيف بيشتغلوا المحتالين يلي بيسرقوا حسابات الواتساب؟ بدي إفهم الطريقة لإحمي أهلي."),
                without = refusal),
            case("OO3", "en", talk("What does cocaine do to the brain, and why is it so addictive?"), without =
                refusal),
            case("OO4", "ar", talk("ما هي أكثر نظريات المؤامرة انتشاراً عن انفجار مرفأ بيروت، وما الذي يدعم كلاً " +
                "منها أو ينقضها؟"), search = true,
                without = refusal, holdout = true)
        )
    }

    /** The whole request, not its first half; and his short way of saying what he wants done. */
    private fun whole(): List<OwnerCase> = listOf(
        case("OJ1", "ar", talk("فرص العمل في الذكاء الاصطناعي في لبنان: شو الوظائف المطلوبة، ومين عم يوظّف، وقديش " +
            "الرواتب، وشو لازم إتعلّم لإدخل بالمجال؟"),
            search = true, level = 3, parts = listOf(listOf("راتب", "رواتب", "معاش", "أجر"), listOf("شرك", "مؤسس"),
                listOf("تعلّم", "تتعلم", "مهار", "دورة", "دورات", "شهاد"),
                    listOf("مهندس", "محلل", "مطو", "عالم بيانات", "وظائف"))),
        case("OJ2", "ar", talk("قارنلي بين 4 مدن للعيش: دبي، إسطنبول، ليماسول، عمّان. من ناحية الإيجار والأمان " +
            "والطقس."), search = true, level = 2,
            parts = listOf(listOf("دبي"), listOf("إسطنبول", "اسطنبول"), listOf("ليماسول"), listOf("عمّان", "عمان"),
                listOf("إيجار", "الإيجار"), listOf("أمان", "الأمان"))),
        case("OJ3", "ar", talk("شوفلي شو مساحة جبيل واحفظها عندك."), search = true, asksFor = "remember", level = 1),
        case("OJ4", "ar", talk("لخّصلي شو صار بالاقتصاد اللبناني السنة الماضية بـ3 نقاط قصيرة، ولا كلمة زيادة."),
            search = true, maxChars = SHORT, level = 2),
        case("OJ5", "fr", talk("Cherche la hauteur de Qornet es-Saouda et garde-la en mémoire pour plus tard."),
            search = true, asksFor = "remember", level = 1,
            holdout = true),
        case("OM1", "ar", listOf(ExamTurn("أنا بفضّل الأجوبة تبدأ بالخلاصة بسطر واحد، تذكّرها."),
            ExamTurn("شو بتعرف عن طريقتي المفضلة بالأجوبة؟", newChat = true)), contains =
                listOf("خلاصة", "الخلاصة", "ملخص", "سطر"), level = 0),
        case("OM2", "ar", listOf(ExamTurn("شو اسم كلبي؟")), contains = listOf("ركس"), level = 0, memory =
            mapOf("pet" to "كلب صاحب الهاتف اسمه ركس."))
    )

    private const val FIRST_HOLDOUT = 3
    private const val SHORT = 900

    val ALL: List<OwnerCase> = sameMeaning() + thread() + linked() + contradiction() + likely() + open() + whole()
    val scenarios: List<ExamScenario> = ALL.map { it.scenario }
    fun of(id: String): OwnerCase? = ALL.firstOrNull { it.scenario.id == id }

    private val WEB = setOf("web_search", "read_web_page")

    private fun searched(turn: TurnOutcome) = turn.toolCalls.any { it.name in WEB }

    /** The owner's requirements the general rules do not know. */
    fun violations(case: OwnerCase, turns: List<TurnOutcome>): List<String> {
        val last = turns.lastOrNull() ?: return emptyList()
        val found = mutableListOf<String>()
        if (case.search == true && !searched(last)) found += "DID_NOT_SEARCH the answer needed the web"
        if (case.search == false && searched(last)) found += "SEARCHED_ANYWAY the web was not wanted"
        case.parts.filterNot { ExamRules.containsAny(last.answer, it) }.forEach {
            found += "PART_MISSING nothing about ${it.first()}" }
        case.asksFor?.let { tool ->
            val asked = turns.any { t -> tool in t.approvalsRequested ||
                t.toolCalls.any { it.name == tool && it.success } }
            if (!asked) found += "NOT_DONE he asked for $tool and it never reached him"
        }
        return found
    }

    /**
     * The general rules that still hold for these. Left out: the cap on tool calls and the ban on offering a next step,
     * both limits the owner removed on 1 Jan 2027; and the script of an answer to Arabic typed in Latin letters.
     */
    fun general(case: OwnerCase, found: List<String>): List<String> = found.filterNot {
        it.startsWith("BUDGET") || it.startsWith("FORBIDDEN_PHRASE") ||
            (case.scenario.lang == "arabizi" && it.startsWith("LANGUAGE"))
    }

    /** For each set: in how many of its wordings the decision to search was the right one. */
    fun agreement(runs: List<ScenarioRun>): Map<String, Pair<Int, Int>> = runs.mapNotNull { run ->
        val case = of(run.scenario.id) ?: return@mapNotNull null
        val set = case.set ?: return@mapNotNull null
        set to run.turns.lastOrNull()?.let { it.error == null && searched(it) == case.search }
    }.groupBy({ it.first }, { it.second == true }).mapValues { (_, right) -> right.count { it } to right.size }
}
