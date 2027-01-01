package org.ecangi.agent.iaaa.deepmemory

/**
 * Extractive summary of a long conversation, made on the phone: the owner's first request plus the sentences
 * that carry decisions, plans, dates, amounts and names — copied word for word (never invented), newest last.
 */
object LocalSummary {
    const val MAX = 2500
    private val SENTENCE = Regex("(?<=[.!؟?\\n])\\s+")
    private val KEY = Regex("(?i)\\p{Nd}|(?<!\\p{L})(?:قررت|قرّرت|قررنا|اتفقنا|رح |رح|سوف|بدي|بدنا|موعد|لازم|deadline|decided|agreed|will|plan|must|need to|décidé|rendez-vous|il faut|je vais)(?!\\p{L})")

    /** Pure: [older] = (role, text) pairs not shown to the model any more; [previous] = the summary so far. */
    fun summarize(previous: String?, older: List<Pair<String, String>>): String {
        val owner = older.filter { it.first == "user" }.map { it.second.trim() }.filter { it.isNotEmpty() }
        if (owner.isEmpty()) return previous.orEmpty()
        val picked = LinkedHashSet<String>()
        previous?.takeIf { it.isNotBlank() }?.let { picked += it.trim() } ?: picked.add("Owner first asked: " + owner.first().take(300))
        owner.flatMap { it.split(SENTENCE) }.map { it.trim() }.filter { it.length > 8 && KEY.containsMatchIn(it) }
            .forEach { picked += "- " + it.take(280) }
        val text = picked.joinToString("\n")
        return if (text.length <= MAX) text else text.takeLast(MAX).substringAfter('\n')  // keep the newest
    }
}
