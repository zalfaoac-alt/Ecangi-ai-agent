package org.ecangi.agent.iaaa.cite

/** Conservative lexical gate for factual requests; no network or Android dependencies. */
internal object ResearchNeed {
    private val direct = Regex("""^(?:hello|hi|hey|bonjour|salut|merci|thanks|مرحبا|مرحباً|السلام عليكم|شكرا|شكراً)[\s!.؟?]*$""")
    private val creative = Regex("""^(?:please\s+)?(?:write|draft|translate|rewrite|summarize|explain the concept of|define|écris|rédige|traduis|résume|définis|explique le concept|اكتب|صغ|ترجم|لخص|عرّف|عرف|اشرح مفهوم)(?:\s|$)""")
    private val self = Regex("""^(?:who are you|what can you do|what is your name|qui es-tu|que peux-tu faire|من أنت|ما اسمك|ماذا تستطيع أن تفعل|what is eagle|qu'est-ce qu'eagle|ما هو إيغل)[\s?؟.!]*$""")
    private val stable = Regex("""^(?:what is|how does|qu'est-ce que|comment fonctionne|ما هو|ما هي|كيف يعمل)\s+(?:photosynthesis|gravity|a triangle|machine learning|artificial intelligence|la photosynthèse|la gravité|un triangle|التمثيل الضوئي|الجاذبية|المثلث|الذكاء الاصطناعي)[\s?؟.!]*$""")
    private val facts = Regex("""\b(?:population|price|cost|salary|statistics|number|how many|how much|when|date|year|current|currently|latest|today|president|prime minister|record|compare|comparison|versus|rank|gdp|inflation|law|verify|research|search|combien|prix|coût|salaire|nombre|quand|date|année|actuel(?:le)?|aujourd'hui|président|record|compare[rz]?|comparaison|classement|pib|inflation|loi|vérifie|recherche)\b|(?:عدد|سكان|سعر|أسعار|تكلفة|كم|متى|تاريخ|عام|سنة|حالي|الحالي|الحالية|اليوم|أحدث|رئيس|رقم قياسي|قارن|مقارنة|ترتيب|إحصاء|احصاء|ناتج|تضخم|قانون|تحقق|ابحث)""")
    private val followUp = Regex("""^(?:and|et|وماذا عن|وماذا|و)\s*[^?؟.!]{1,60}[?؟]$""")
    fun requiresResearch(question: String): Boolean {
        val q = question.trim().lowercase(java.util.Locale.ROOT)
        if (q.isEmpty() || direct.matches(q) || self.matches(q) || stable.matches(q) || creative.containsMatchIn(q)) return false
        return facts.containsMatchIn(q) || followUp.matches(q) || q.any { it.isDigit() }
    }
}
