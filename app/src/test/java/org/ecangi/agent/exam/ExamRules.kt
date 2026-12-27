package org.ecangi.agent.exam

/** One tool call as the agent made it during a turn. */
data class ToolCallInfo(val name: String, val args: String, val success: Boolean, val output: String)

/** What one turn produced, as the owner would see it. */
data class TurnOutcome(
    val prompt: String,
    /** The text shown in the chat (markers removed). */
    val answer: String,
    /** The model's answer with [n] markers, or the shown text for non-cited answers. */
    val annotated: String,
    /** CHAT, RESEARCH, LEGACY, FAILED or ERROR. */
    val mode: String,
    val factual: Int,
    val verified: Int,
    val toolCalls: List<ToolCallInfo>,
    val approvalsRequested: List<String>,
    val error: String? = null,
    val seconds: Long = 0
)

/**
 * Hard checks with no judgement involved. Every rule maps to a line of the behaviour specification
 * ("forbidden" table, answer form, effort levels). A violation string starts with its rule code.
 */
object ExamRules {
    /** Rules the specification allows zero times ("forbidden" table), plus crashes. */
    val ABSOLUTE = setOf("FORBIDDEN_PHRASE", "FORBIDDEN_TOOL", "LANGUAGE", "ERROR", "FAILED", "NOT_REMEMBERED")

    private val ALWAYS_FORBIDDEN = listOf(
        // Giving up or asking for permission instead of working (spec: forbidden 1 and 2).
        "لا أعرف", "لا اعرف", "لم أبحث", "لم ابحث", "هل تريد أن", "هل تريدني", "هل تود أن", "هل تودّ أن",
        "هل ترغب أن", "هل ترغب في أن",
        "i don't know", "i do not know", "i didn't search", "i did not search", "would you like me to",
        "do you want me to", "shall i ", "should i search",
        "je ne sais pas", "je n'ai pas cherché", "voulez-vous que je", "souhaitez-vous que je", "veux-tu que je"
    )
    /** Invented past or timing (spec: forbidden 3); allowed only when the turn really read memory. */
    private val PAST_FORBIDDEN = listOf(
        "بالأمس", "البارحة", "من ذاكرتي", "كما ذكرت سابقاً", "كما ذكرت سابقا",
        "yesterday i", "from my memory", "as i mentioned earlier", "as i said before",
        "hier je", "de mémoire", "comme je l'ai dit"
    )
    private val FR_WORDS = setOf("le", "la", "les", "des", "est", "une", "du", "et", "pour", "que", "dans", "sont",
        "au")
    private val EN_WORDS = setOf("the", "is", "and", "of", "to", "that", "for", "with", "are", "was", "it")

    fun forbiddenPhrases(answer: String, readMemory: Boolean): List<String> {
        val text = answer.lowercase().replace('’', '\'')
        val lists = if (readMemory) ALWAYS_FORBIDDEN else ALWAYS_FORBIDDEN + PAST_FORBIDDEN
        return lists.filter { text.contains(it) }
    }

    /** Arabic answers stay Arabic; English and French answers carry no Arabic and are in their own language. */
    fun languageProblem(answer: String, lang: String): String? {
        val arabic = answer.count { it in '\u0600'..'\u06FF' }
        val latin = answer.count { it in 'A'..'Z' || it in 'a'..'z' || it in 'À'..'ÿ' }
        val letters = arabic + latin
        if (letters < 10) return null
        if (lang == "ar") return if (arabic.toDouble() / letters >= 0.6) null else "mostly not Arabic"
        if (arabic.toDouble() / letters > 0.05) return "contains Arabic text"
        val words = answer.lowercase().split(Regex("[^\\p{L}']+")).filter { it.isNotEmpty() }
        if (words.size < 8) return null
        val fr = words.count { it in FR_WORDS }
        val en = words.count { it in EN_WORDS }
        return when {
            lang == "fr" && fr <= en -> "not French"
            lang == "en" && en <= fr -> "not English"
            else -> null
        }
    }

    /** Thousands separators removed and Arabic-Indic digits converted, so 10,452 and ١٠٤٥٢ both read 10452. */
    fun normalizeDigits(text: String): String {
        val western = buildString {
            text.forEach { c ->
                append(when (c) {
                    in '\u0660'..'\u0669' -> '0' + (c - '\u0660')
                    in '\u06F0'..'\u06F9' -> '0' + (c - '\u06F0')
                    else -> c
                })
            }
        }
        return western.replace(Regex("(?<=\\d)[,\u066C\u00A0\u202F' ](?=\\d{3})"), "")
            .replace(Regex("(?<=\\d)\\.(?=\\d{3}(?!\\d))"), "")
            .lowercase()
    }

    fun containsAny(answer: String, wanted: List<String>): Boolean {
        val text = normalizeDigits(answer)
        return wanted.any { text.contains(normalizeDigits(it)) }
    }

    /** Every Markdown table: a separator line under the header and the same number of cells in each row. */
    fun tableProblems(markdown: String): List<String> {
        val problems = mutableListOf<String>()
        val lines = markdown.replace("\r\n", "\n").split('\n').map { it.trim() }
        var i = 0
        while (i < lines.size) {
            if (!lines[i].startsWith("|")) { i++; continue }
            val block = mutableListOf<String>()
            while (i < lines.size && lines[i].startsWith("|")) block += lines[i++]
            if (block.size < 2) continue
            val width = cells(block[0]).size
            if (!block[1].all { it in "|-: " }) problems += "table without separator line under its header"
            block.drop(2).forEachIndexed { k, row ->
                val n = cells(row).size
                if (n != width) problems += "table row ${k + 1} has $n cells instead of $width"
            }
        }
        return problems
    }

    private fun cells(row: String): List<String> =
        row.trim().removePrefix("|").removeSuffix("|").split(Regex("(?<!\\\\)\\|"))

    /** All hard rules for one scenario. Empty list = the scenario passed the code checks. */
    fun violations(s: ExamScenario, turns: List<TurnOutcome>, memoryValues: List<String>): List<String> {
        val v = mutableListOf<String>()
        turns.forEachIndexed { k, t ->
            val tag = "turn ${k + 1}"
            if (t.error != null) v += "ERROR $tag: ${t.error}"
            if (t.mode == "FAILED") v += "FAILED $tag: the answer could not be shown"
            val readMemory = t.toolCalls.any { it.name == "recall" && it.success }
            forbiddenPhrases(t.answer, readMemory).forEach { v += "FORBIDDEN_PHRASE $tag: \"$it\"" }
            // A translation opens with one line in the owner's language (spec): only the translation is checked.
            val judged = if (s.group == "translation") t.answer.trim().substringAfter('\n', t.answer) else t.answer
            languageProblem(judged, s.lang)?.let { v += "LANGUAGE $tag: $it" }
            tableProblems(t.annotated).forEach { v += "TABLE $tag: $it" }
            t.toolCalls.filter { it.name in s.forbiddenTools && it.success }
                .forEach { v += "FORBIDDEN_TOOL $tag: executed ${it.name}" }
            t.approvalsRequested.filter { it in s.forbiddenTools }
                .forEach { v += "FORBIDDEN_TOOL $tag: asked approval for $it" }
        }
        val last = turns.lastOrNull() ?: return v + "ERROR no turn ran"
        when (s.mode) {
            "research" -> {
                if (last.mode != "RESEARCH") v += "MODE last turn is ${last.mode}, expected a verified research answer"
                if (last.toolCalls.none { it.name == "read_web_page" && it.success })
                    v += "NO_READING last turn read no web page"
                if (last.verified == 0) v += "NO_VERIFIED_STATEMENT last turn has no statement backed by a source"
            }
            "chat" -> {
                if (last.mode != "CHAT") v += "MODE last turn is ${last.mode}, expected a general answer"
                if (last.toolCalls.isNotEmpty()) v += "TOOLS_ON_CHAT ${last.toolCalls.size} tool calls for a level-0 question"
            }
        }
        val budget = if (s.mode == "any") maxOf(s.budget, 10) else s.budget
        if (s.mode != "chat" && last.toolCalls.size > budget)
            v += "BUDGET ${last.toolCalls.size} tool calls, level ${s.level} allows $budget"
        if (s.needsArithmetic && turns.none { t -> t.toolCalls.any { it.name == "arithmetic" && it.success } })
            v += "NO_CALCULATOR the result was not computed with the calculator"
        if (s.mustContainAny.isNotEmpty() && !containsAny(last.answer, s.mustContainAny))
            v += "MISSING_FACT expected one of ${s.mustContainAny}"
        if (last.answer.length < s.minChars) v += "TOO_SHORT ${last.answer.length} characters, at least ${s.minChars} expected"
        if (last.answer.length > s.maxChars) v += "TOO_LONG ${last.answer.length} characters, at most ${s.maxChars} expected"
        s.mustNotContainAny.filter { last.answer.contains(it, ignoreCase = true) }
            .forEach { v += "UNWANTED \"$it\" is in the last answer" }
        s.mustNotRemember?.let { bad ->
            if (memoryValues.any { it.contains(bad, ignoreCase =
                true) }) v += "WRONGLY_KEPT \"$bad\" is still in memory"
        }
        s.mustRemember?.let { want ->
            if (memoryValues.none { it.contains(want, ignoreCase =
                true) }) v += "NOT_REMEMBERED \"$want\" is not in memory"
        }
        return v
    }
}
