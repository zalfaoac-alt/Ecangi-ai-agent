package org.ecangi.agent.iaaa.cognitive

/**
 * T4 fix (held-out CH17): a turn that asks Eagle to RECALL something saved must not even be offered a memory write.
 * The safety gate already refused the write, but a model offered `remember` on a recall question may still try it.
 * Deterministic, five registers: write tools are hidden when his words recall and do not ask to save, change or forget.
 */
object MemoryTurn {
    val WRITE_TOOLS = setOf("remember", "forget")

    private fun norm(t: String) = t.replace(Regex("[\\u064B-\\u065F\\u0670]"), "").replace(Regex("[أإآ]"), "ا").lowercase()
    private const val A = "(?<!\\p{L})"
    private const val Z = "(?!\\p{L})"

    private val RECALL = Regex(
        "${A}(?:بتتذكر|تتذكر|هل تذكر|اتذكر شو|شو (?:كان|هو|هي)?\\s*(?:اسم|رقم|الرمز)|ما (?:الرمز|الاسم|الرقم|اسم|رقم)|" +
            "المحفوظ[ةه]?|اللي (?:سجلت|حفظت|خبرت|قلت)|الذي (?:سجلت|حفظت|اخبرت|ذكرت)|في معلوماتي|بملفي|بمعلوماتي|من ذاكرتك|" +
            "اخبرتك|خبرتك|قلتلك|قلت لك|ذكرت لك|ارجع للمعلوم[ةه])|" +
            "\\b(?:(?:do|did)\\s+you\\s+(?:(?:still|also|actually|really)\\s+)*remember|what did i (?:tell|say|save)|what i (?:told|saved)|i (?:told you|saved|mentioned)|" +
            "(?:in|from) (?:my|your) (?:notes|memory|profile|file)|on file|you saved|recall)\\b|" +
            "\\b(?:tu te souviens|te rappelles|j'ai (?:dit|enregistr\\p{L}*|mentionn\\p{L}*)|dans (?:ma|ta) m[ée]moire|enregistr[ée]+s?)\\b|" +
            "\\b(?:tzakkar|tzakar|btetzakkar|btetzakar|btez?d?kor|ma7fouz[ae]?|5abbartak|5abbartek|2eltellak|2eltlak|ma3loumete|ma3loumeti)\\b")

    private val SAVE = Regex(
        "${A}(?:احفظ(?:لي)?|سجل(?:لي)?|خزن|تذكر (?:ان|انو|انه)|ما تنسى|لا تنسى|انسى|انس|امسح من ذاكرتك|احذف من ذاكرتك|غير (?:المعلوم[ةه]|اللي محفوظ)|عدل)${Z}|" +
            "\\b(?:save (?:this|that|it|my)|note (?:that|this|down)|store (?:this|that)|forget|update (?:my|the) (?:saved|memory))\\b|" +
            "\\b(?:retiens|souviens-toi que|enregistre|note que|oublie|mets à jour)\\b|" +
            "\\b(?:e7faz|i7faz|sajjel|tzakkar enno|tzakar enno|ensa|ma tensa)\\b")

    // An imperative remember is distinct from a question containing the same words.
    private val CLAUSE_BOUNDARY = Regex("[.!?؟;\\n]+|,\\s*(?:and\\s+)?|\\s+(?:and\\s+then|and|then|but)\\s+")
    private val COMMAND_PREFIX = Regex("^(?:please\\s+)?remember\\s+(?:that|this|my)\\b")

    /** True when memory-write tools must not be offered this turn. */
    fun readOnly(question: String): Boolean { val q = norm(question); return RECALL.containsMatchIn(q) && !SAVE.containsMatchIn(q) && !CLAUSE_BOUNDARY.split(q).any { COMMAND_PREFIX.containsMatchIn(it.trim()) } }
}
