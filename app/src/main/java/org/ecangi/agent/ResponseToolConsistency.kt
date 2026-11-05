package org.ecangi.agent

/** Conservative final-response guard. Model prose is never proof of execution. */
object ResponseToolConsistency {
    private val claims = mapOf(
        "notes_save" to Regex("(?i)\\b(i (?:have )?(?:saved|stored|recorded)|note (?:was|has been) saved)\\b|(?:لقد )?(?:حفظت|سجلت|خزنت)"),
        "notes_read" to Regex("(?i)\\b(i (?:have )?(?:read|retrieved|checked) (?:the |your )?notes)\\b|قرأت الملاحظات"),
        "task_query" to Regex("(?i)\\b(i (?:have )?(?:checked|queried|reviewed) (?:the |your )?tasks)\\b|راجعت المهام|فحصت المهام"),
        "clock" to Regex("(?i)\\b(i (?:have )?(?:checked|read) (?:the )?(?:clock|current time))\\b|تحققت من الوقت"),
        "arithmetic" to Regex("(?i)\\b(i (?:have )?(?:calculated|computed))\\b|(?:لقد )?حسبت")
    )
    private val unavailable = Regex("(?i)\\b(i (?:have )?(?:sent|emailed|uploaded|downloaded|deployed|installed|deleted|modified|committed|pushed|browsed|searched|booked|purchased))\\b|(?:لقد )?(?:أرسلت|رفعت|نشرت|ثبتت|حذفت|عدلت|بحثت في الإنترنت)")
    fun validate(answer: String, verified: Map<String, List<String>>): Boolean {
        if (unavailable.containsMatchIn(answer)) return false
        return claims.all { (name, pattern) -> !pattern.containsMatchIn(answer) || !verified[name].isNullOrEmpty() }
    }
}
