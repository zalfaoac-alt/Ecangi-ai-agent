package org.ecangi.agent

/** Fail-closed classifier: no saved tasks or tool-like requests may bypass the swarm. */
object FastPathPolicy {
    private val unsafe = Regex(
        """(?i)https?://|www\\.|\\b(email|sms|call|send|save|delete|open|search|research|latest|today|weather|news|price|stock|appointment|schedule|remind|calculate|contact|file|document|invoice|payment|bank|medical|legal|execute|tool|memory|task|notification)\\b|أرسل|ابحث|احفظ|احذف|اتصل|افتح|ذكّر|احسب|نفّذ|الآن|اليوم|الأخبار|الطقس|الأسعار|ملف|مستند|بريد|رسالة|موعد|حساب|دفع|طبي|قانوني|المخزون|مهام|إشعار"""
    )
    private val simple = Regex(
        """(?i)^(hi|hello|hey|thanks|thank you|good morning|good evening|how are you|what is|what's|explain|define|tell me about|مرحبا|مرحباً|أهلا|أهلاً|شكرا|شكراً|صباح الخير|مساء الخير|كيف حالك|ما هو|ما هي|اشرح|عرّف|ما الفرق بين).*"""
    )
    fun eligible(goal: String, taskId: String?, deferredTools: Set<String>): Boolean =
        taskId == null && deferredTools.isEmpty() && goal.length in 2..240 &&
            !unsafe.containsMatchIn(goal) && simple.matches(goal.trim())
}
