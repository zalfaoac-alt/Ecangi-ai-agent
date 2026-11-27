package org.ecangi.agent.iaaa.deepmemory

/**
 * Marks facts about health, money, religion, politics, family conflicts and similar as sensitive: they are kept, but
 * only brought into a reply when the owner's question is about that subject (never in the always-on profile).
 */
object Sensitivity {
    private val WORDS = Regex("(?i)(?<!\\p{L})(?:مرض|مريض|دوا|دواء|أدوية|ادوية|سكري|ضغط الدم|سرطان|عملية جراحية|حامل|طلاق|ديون|دين|قرض|راتب|معاش|" +
        "رصيد|حساب بنكي|دين(?:ي)?|صلاة|حزب|سياسة|محكمة|دعوى|علاج|نفسي|اكتئاب)(?!\\p{L})|" +
        "\\b(?:illness|disease|diabetes|cancer|pregnan\\w*|divorce|debt|loan|salary|bank account|religion|political|lawsuit|therapy|depression|" +
        "maladie|diabète|enceinte|divorce|dette|prêt|salaire|religion|procès|thérapie)\\b")

    fun isSensitive(text: String): Boolean = WORDS.containsMatchIn(text)
}
