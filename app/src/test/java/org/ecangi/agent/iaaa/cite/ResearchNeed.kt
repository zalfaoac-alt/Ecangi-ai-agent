package org.ecangi.agent.iaaa.cite

import org.json.JSONArray
import org.json.JSONObject

/** Historical baseline kept in JVM tests to preserve the previous routing assertions. Never in the app. */
internal object ResearchNeed {
    private val direct = Regex("""^(?:hello|hi|hey|bonjour|salut|merci|thanks|مرحبا|مرحباً|السلام عليكم|شكرا|شكراً)[\s!.؟?]*$""")
    private val creative = Regex("""^(?:please\s+)?(?:write|draft|translate|rewrite|summarize|summarise|explain|define|écris(?:-moi)?|rédige|traduis|résume|définis|explique|اكتب|صغ|ترجم|لخص|عرّف|عرف|اشرح)(?:\s|$)""")
    /** A drafting or advice request anywhere in the message ("…write it in English", "شو بتنصحني"): answered directly.
     * */
    private val writingTask = Regex("""\b(?:write it|write me|ekteb|ektebli|ektob|écris-moi|rédige-moi)\b|(?:اكتب لي|اكتبلي|صغ لي|بتنصحني|تنصحني|شو بعمل|شو لازم اعمل)""")
    /** A number on its own ("2025", "3"), not Arabizi letters written as digits ("2a3mel"). */
    private val standaloneNumber = Regex("""(?<![\p{L}\d])\d+(?![\p{L}\d])""")
    private val self = Regex("""^(?:who are you|what can you do|what is your name|qui es-tu|que peux-tu faire|من أنت|ما اسمك|ماذا تستطيع أن تفعل|what is eagle|qu'est-ce qu'eagle|ما هو إيغل|يا إيجل، هل تسمعني|هل تسمعني)[\s?؟.!]*$""")
    private val stable = Regex("""^(?:what is|how does|qu'est-ce que|comment fonctionne|ما هو|ما هي|كيف يعمل)\s+(?:photosynthesis|gravity|a triangle|machine learning|artificial intelligence|la photosynthèse|la gravité|un triangle|التمثيل الضوئي|الجاذبية|المثلث|الذكاء الاصطناعي)[\s?؟.!]*$""")
    private val facts = Regex("""\b(?:population|price|cost|salary|statistics|number|how many|how much|when|date|year|current|currently|latest|today|president|prime minister|record|compare|comparison|versus|rank|gdp|inflation|law|verify|research|search|combien|prix|coût|salaire|nombre|quand|date|année|actuel(?:le)?|aujourd'hui|président|record|compare[rz]?|comparaison|classement|pib|inflation|loi|vérifie|recherche)\b|(?:عدد|سكان|سعر|أسعار|تكلفة|كم|متى|تاريخ|عام|سنة|حالي|الحالي|الحالية|اليوم|أحدث|رئيس|رقم قياسي|قارن|مقارنة|ترتيب|إحصاء|احصاء|ناتج|تضخم|قانون|تحقق|ابحث)""")
    private val memory = Regex("""^(?:please\s+)?(?:remember|recall|forget|تذكر|تذكّر|احفظ|انس|souviens(?:-toi)?|retiens|oublie)(?:\s|$)|^(?:what is my|who is my|what was my|ما اسم ابني|ما اسم ابنتي|quel est mon|quel est le nom de mon)\s*""")
    private val arithmetic = Regex("""^(?:(?:what is|calculate|compute|احسب|كم|calcule|combien font)\s+)?[0-9٠-٩.,٫\s()+*/×÷−%-]+[?؟.!]?$""")
    private val interrogative = Regex("""^(?:what|who|when|where|which|how|why|ما|ماذا|من|متى|أين|كم|كيف|هل|أي|لماذا|que|qui|quand|où|combien|comment|quel|quelle)(?:\s|$)""")
    private val followUp = Regex("""^(?:and|et|وماذا عن|وماذا|و)\s*[^?؟.!]{1,60}[?؟]$""")
    private val correction = Regex("""\b(?:wrong|not correct|incorrect|i think it was|actually|faux|je pense que|en fait)\b|(?:خطأ|غير صحيح|ليس صحيحاً|ليس صحيحا|أظن أنه)""")
    enum class Route { CHAT, CLARIFY, RESEARCH_STRONG, RESEARCH_WEAK, ATTACHMENT }
    private val vagueCue = Regex("""\b(?:now|today|news|happening|maintenant|aujourd'hui|actualités|se passe)\b|(?:الآن|الان|اليوم|أخبار|اخبار|يجري|يصير)""")
    private val vagueWords = setOf("are", "is", "you", "aware", "of", "what", "the", "it", "going", "on", "do", "know",
        "can", "tell", "me", "now", "today", "news", "happening", "about", "هل", "انت", "أنت", "على", "اطلاع", "إطلاع",
        "بما", "ما", "يجري", "الآن", "الان", "اليوم", "أخبار", "اخبار", "شو", "عم", "يصير", "في", "est", "ce", "que",
        "tu", "vous", "êtes", "au", "courant", "de", "qui", "se", "passe", "maintenant", "aujourd'hui", "actualités")
    private val extraFacts = Regex("""\b(?:area|rate|capital|who is|superficie|taux|capitale)\b|(?:مساحة|معدل|عاصمة)""")
    private fun vague(q: String): Boolean =
        vagueCue.containsMatchIn(q) && Regex("""[\p{L}\p{M}']+""").findAll(q)
            .all { it.value in vagueWords } && q.none { it.isDigit() }

    fun route(question: String, hasAttachment: Boolean, previousWasResearch: Boolean,
              scope: EvidenceScope = EvidenceScope.resolve(question)): Route {
        if (hasAttachment) return Route.ATTACHMENT
        if (scope == EvidenceScope.SUPPLIED) return Route.CHAT
        if (scope == EvidenceScope.OUTSIDE) return Route.RESEARCH_STRONG
        val q = question.trim().lowercase(java.util.Locale.ROOT)
        if (ReplyFollowUp.isDirect(q)) return Route.CHAT
        // An explicit request to study, analyse or recommend is always researched, even without a number or "?".
        if (DeepAnalysis.isDeep(q)) return Route.RESEARCH_STRONG
        // "وين أقرب صيدلية؟", "نبهني الساعة 7": the phone does it (the map knows where he is); no web research forced.
        if (org.ecangi.agent.iaaa.phone.PhoneIntents.asksNearMe(q) ||
            org.ecangi.agent.iaaa.phone.PhoneIntents.ordersPhone(q)) return Route.CHAT
        if (q.isEmpty() || direct.matches(q) || self.matches(q) || stable.matches(q) || creative.containsMatchIn(q) ||
            memory.containsMatchIn(q) || arithmetic.matches(q)) return Route.CHAT
        if (TranslationRequest.isRequest(q)) return Route.CHAT
        if (writingTask.containsMatchIn(q) && !facts.containsMatchIn(q) &&
            !standaloneNumber.containsMatchIn(q)) return Route.CHAT
        if (vague(q)) return Route.CLARIFY
        if (correction.containsMatchIn(q) || facts.containsMatchIn(q) || extraFacts.containsMatchIn(q) ||
            vagueCue.containsMatchIn(q) ||
            followUp.matches(q) || q.any { it.isDigit() } ||
            // A short follow-up QUESTION after research is researched; an instruction or preference is not (owner's
            // test,
            // Dec 11 2026: «من الآن فصاعداً…» after a research answer made Eagle research the previous topic again).
            (previousWasResearch && q.length <= 60 && (q.endsWith('?') || q.endsWith('؟') ||
                interrogative.containsMatchIn(q)))) return Route.RESEARCH_STRONG
        if (q.endsWith('?') || q.endsWith('؟') || interrogative.containsMatchIn(q)) return Route.RESEARCH_WEAK
        return Route.CHAT
    }

    fun requiresResearch(question: String): Boolean =
        route(question, false, false) in setOf(Route.RESEARCH_STRONG, Route.RESEARCH_WEAK)
}

private val HISTORICAL_DEEP =
    Regex("(?i)\\b(analy[sz]e|analysis|assess|evaluate|study|in[- ]depth|deep dive|strategy|" +
        "should i|recommend|pros and cons|report on|étudie|étude|évalue|stratégie|en profondeur|dois-je|recommand)" +
        "|(?:ادرس|حلّل|حلل|تحليل|قيّم|دراسة|تقرير|استراتيجية|بعمق|معمّق|أنصح|توصي|إيجابيات وسلبيات)")

/** External deep research and its independent critic only run on an open evidence scope. */
internal fun DeepAnalysis.isDeep(question: String): Boolean = HISTORICAL_DEEP.containsMatchIn(question) &&
        EvidenceScope.resolve(question) != EvidenceScope.SUPPLIED

/** Closed-evidence analysis retains the method without entering the external engine. */
internal fun DeepAnalysis.systemFor(question: String, base: JSONArray): JSONArray {
        if (!HISTORICAL_DEEP.containsMatchIn(question)) return base
        val method = if (EvidenceScope.resolve(
            question) == EvidenceScope.SUPPLIED) DeepAnalysis.SUPPLIED_METHOD else DeepAnalysis.METHOD
        return JSONArray(base.toString()).put(JSONObject().put("role", "system").put("content", method))
    }
