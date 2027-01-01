package org.ecangi.agent.iaaa.deepmemory

/**
 * Marks facts about health, money, religion, politics, family conflicts and similar as sensitive: they are kept, but
 * only brought into a reply when the owner's question is about that subject (never in the always-on profile).
 */
object Sensitivity {
    /** The Arabic words as they stand alone; what joins them ("and", "the", "my") is allowed around each one. */
    private const val ARABIC = "مرض|مرضى|أمراض|امراض|مريض|دوا|دواء|أدوي[ةت]|ادوي[ةت]|سكري|ضغط الدم|سرطان|عملية جراحية|حامل|طلاق|ديون|دين|" +
        "قرض|قروض|راتب|رواتب|معاش|رصيد|حساب بنكي|صلا[ةت]|حزب|سياس[ةت]|سياسي|محكم[ةت]|دعوى|علاج|نفسي|اكتئاب"
    private const val BEFORE = "(?:[وف]?(?:لل|[بلك]?ال|[بلك])?)"
    private const val AFTER = "(?:ي|ك|ه|ها|نا|هم|هن|كم|كن|ة|ات|ية|ين|ون)?"

    // "والدين" are parents far more often than "and the religion".
    private val WORDS = Regex("(?i)(?<!\\p{L})(?!والدين)$BEFORE(?:$ARABIC)$AFTER(?!\\p{L})|" +
        "\\b(?:illness(?:es)?|diseases?|diabetes|diabetic|cancer|pregnan\\w*|divorced?|debts?|loans?|salar(?:y|ies)|bank account|" +
        "religio(?:n|us)|political|politics|lawsuit|therapy|depression|depressed|" +
        "maladies?|malade|diabète|diabétique|enceinte|divorcée?|dettes?|prêts?|salaires?|religieu(?:x|se)|politique|procès|" +
        "thérapie|dépression)\\b")

    /** Vowel signs and the stretching dash are no part of the word. */
    private val SIGNS = Regex("[\\u064B-\\u0652\\u0670\\u0640]")

    fun isSensitive(text: String): Boolean = WORDS.containsMatchIn(SIGNS.replace(text, ""))
}
