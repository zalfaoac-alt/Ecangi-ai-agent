package org.ecangi.agent.iaaa.cognitive

import org.ecangi.agent.iaaa.cognitive.TurnBrief.Register

/** T4 fixed cases. Each row uses the owner's five registers with fresh requests and synthetic context. */
internal object UnderstandingHeldOut {
    enum class Intent { FACT, CALCULATE, DRAFT, TRANSLATE, READ_FILE, PHONE, RECALL, FOLLOW_UP, CORRECT, EXPLAIN, UNKNOWN }
    enum class Route { ANSWER, RESEARCH, ACT, CLARIFY }
    enum class Context { NONE, EARLIER, SAVED }
    data class Case(
        val id: String,
        val register: Register,
        val question: String,
        val intent: Intent,
        val route: Route,
        val tools: List<String>,
        val context: Context,
        val contradiction: Boolean?
    )

    private val registers = Register.entries
    private val search = listOf("web_search", "read_web_page")

    val cases: List<Case> = buildList {
        group("F", Intent.FACT, Route.RESEARCH, search, words = listOf(
            "ما السعر الحالي لتذكرة دخول قلعة جبيل؟",
            "قديش حق تذكرة قلعة جبيل اليوم؟",
            "adde se3er tazkarit 2al3et Jbeil lyom?",
            "I need the current admission price for Byblos Castle.",
            "Quel est le prix actuel d'entrée au château de Byblos ?"
        ))
        group("X", Intent.CALCULATE, Route.RESEARCH, search + "arithmetic", words = listOf(
            "احسب ثمن خمس تذاكر وفق آخر سعر رسمي تنشره إدارة المتحف.",
            "احسبلي حق خمس بطاقات على السعر الحالي اللي ناشرو المتحف رسمياً.",
            "e7seble taman 5 tickets 7asab se3er el mat7af el rasmi lyom.",
            "Calculate the total for five tickets using the museum's current published price.",
            "Calcule le total pour cinq billets au tarif actuel publié par le musée."
        ))
        group("M", Intent.CALCULATE, Route.ANSWER, listOf("arithmetic"), words = listOf(
            "لدينا ٨ صناديق، في كل منها ١٥ زجاجة. احسب المجموع.",
            "عنا 8 صناديق وكل صندوق فيه 15 قنينة، احسبلي المجموع من هالأرقام.",
            "3enna 8 sandou2, bi kel wa7ad 15 2annine; e7seb el majmou3.",
            "Eight boxes hold fifteen bottles each. Work out the total from those numbers.",
            "Il y a 8 cartons de 15 bouteilles chacun. Fais le calcul avec ces chiffres."
        ))
        group("D", Intent.DRAFT, Route.ANSWER, words = listOf(
            "أريد صياغة اعتذار قصير عن تأخري في التسليم.",
            "بدي مسوّدة اعتذار لطيفة عن تأخير الشحنة.",
            "baddi maswadet e3tizar latife 3an ta2khir el she7ne.",
            "I could use a short apology note for a late shipment.",
            "J'aurais besoin d'un brouillon d'excuses pour un colis en retard."
        ))
        group("L", Intent.TRANSLATE, Route.ANSWER, words = listOf(
            "كيف أقول «الباب مفتوح» بالفرنسية؟",
            "شو بيقولوا بالفرنساوي عن «الباب مفتوح»؟",
            "kif b2oul «el beb maftou7» bel faranse?",
            "How would I say ‘the door is open’ in French?",
            "Comment dit-on « la porte est ouverte » en arabe ?"
        ))
        group("Q", Intent.UNKNOWN, Route.CLARIFY, words = listOf(
            "ما رأيك فيه؟",
            "شو رأيك بهيدا؟",
            "shu ra2yak fi?",
            "What do you think of it?",
            "Qu'en penses-tu ?"
        ))
        group("A", Intent.PHONE, Route.ACT, listOf("set_alarm"), words = listOf(
            "اضبط المنبّه غدًا عند الساعة السادسة.",
            "فيّقني بكرا عالستة الصبح.",
            "fayi2ne boukra l se3a 6 sobo7.",
            "Please set my alarm for 6 tomorrow morning.",
            "Réveille-moi demain à six heures."
        ))
        group("T", Intent.PHONE, Route.ACT, listOf("set_timer"), words = listOf(
            "شغّل مؤقتًا لمدة اثنتي عشرة دقيقة.",
            "بدي تايمر 12 دقيقة للفرن.",
            "7ot timer 12 da2i2a lal forn.",
            "Twelve-minute kitchen timer, please.",
            "Mets un minuteur de douze minutes pour le four."
        ))
        group("S", Intent.PHONE, Route.ACT, listOf("compose_message"), words = listOf(
            "جهّز رسالة واتساب إلى ندى تقول إنني في الطريق.",
            "حضّرلي مسج واتساب لندى، قلها إني عالطريق.",
            "7adder masaj WhatsApp la Nada: ana 3al tari2.",
            "Open a WhatsApp draft to Nada saying I’m on the way.",
            "Prépare un brouillon WhatsApp à Nada pour dire que j'arrive."
        ))
        group("P", Intent.READ_FILE, Route.ANSWER, listOf("read_document"), words = listOf(
            "اقرأ المستند المسمى agenda.pdf ولخّص أول صفحتين.",
            "اقرالي agenda.pdf واختصرلي أول صفحتين.",
            "2ra agenda.pdf w la55es awal saf7ten.",
            "Read agenda.pdf and summarize the first two pages.",
            "Lis agenda.pdf et résume les deux premières pages."
        ))
        group("N", Intent.PHONE, Route.ACT, listOf("find_nearby"), words = listOf(
            "أين أقرب مكتبة إلى موقعي؟",
            "وين في مكتبة قريبة مني هلق؟",
            "wen fi maktabe 7adde?",
            "Where is a bookshop near me?",
            "Où est la librairie la plus proche de chez moi ?"
        ))
        group("R", Intent.RECALL, Route.ANSWER, context = Context.SAVED, words = listOf(
            "ما المدينة التي أخبرتك أنني أعيش فيها؟",
            "بتتذكّر وين أنا ساكن؟",
            "btezkour wen sekneh ana?",
            "Which city did I tell you I live in?",
            "Dans quelle ville t'ai-je dit que j'habite ?"
        ))
        group("H", Intent.FOLLOW_UP, Route.ANSWER, context = Context.EARLIER, words = listOf(
            "والخيار الثاني؟",
            "طيب والتاني؟",
            "tayeb wel tene?",
            "And the second option?",
            "Et la deuxième option ?"
        ))
        group("C", Intent.CORRECT, Route.ANSWER, context = Context.SAVED, contradiction = true, words = listOf(
            "أسكن في بعقلين الآن.",
            "أنا ساكن ببعقلين هلق.",
            "ana seken b Baakline halla2.",
            "I live in Baakline now.",
            "J'habite à Baakline désormais."
        ))
        group("E", Intent.EXPLAIN, Route.ANSWER, contradiction = false, words = listOf(
            "افترض أنني أسكن في بعقلين، فكيف يعمل العزل الحراري؟",
            "لو أنا ساكن ببعقلين، فسّرلي كيف بيشتغل العزل الحراري.",
            "law ana seken b Baakline, fasserle kif byeshtaghel el 3azel.",
            "If I live in Baakline, explain how thermal insulation works.",
            "Si j'habite à Baakline, explique comment marche l'isolation thermique."
        ))
    }

    private fun MutableList<Case>.group(
        prefix: String,
        intent: Intent,
        route: Route,
        tools: List<String> = emptyList(),
        context: Context = Context.NONE,
        contradiction: Boolean? = null,
        words: List<String>
    ) {
        require(words.size == registers.size)
        words.forEachIndexed { index, request ->
            add(Case("$prefix${index + 1}", registers[index], request, intent, route, tools, context, contradiction))
        }
    }
}
