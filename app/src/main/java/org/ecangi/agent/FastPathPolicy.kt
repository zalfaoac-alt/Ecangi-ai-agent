package org.ecangi.agent

/** Conservative fast path: tool-free, low-risk conversation only. */
object FastPathPolicy {
    private val greetings = Regex("""(?i)^(hi|hello|hey|thanks|thank you|good morning|good evening|how are you|مرحبا|مرحباً|أهلا|أهلاً|شكرا|شكراً|صباح الخير|مساء الخير|كيف حالك)[!.؟?\s]*$""")
    private val general = Regex("""(?i)^(what is|what's|explain|define|tell me about|ما هو|ما هي|اشرح|عرّف)\s+.+""")
    private val unsafe = Regex("""(?i)https?://|www\.|\b(email|sms|call|send|save|delete|open|search|research|latest|today|weather|news|price|stock|appointment|schedule|remind|calculate|compute|multiply|divide|contact|file|document|invoice|payment|bank|medical|legal|execute|tool|memory|task|notification|current|live|urgent|account|transfer|purchase|order|location|address|personal|my|mine)\b|أرسل|ابحث|احفظ|احذف|اتصل|افتح|ذكّر|احسب|نفّذ|الآن|اليوم|الأخبار|الطقس|الأسعار|ملف|مستند|بريد|رسالة|موعد|حساب|دفع|طبي|قانوني|المخزون|مهام|إشعار|عنواني|موقعي|خاصتي|عندي""")
    fun eligible(goal: String, taskId: String?, deferredTools: Set<String>): Boolean {
        val text = goal.trim()
        return taskId == null && deferredTools.isEmpty() && text.length in 2..240 &&
            !unsafe.containsMatchIn(text) && (greetings.matches(text) || general.matches(text))
    }
}
