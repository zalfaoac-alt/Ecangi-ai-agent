package org.ecangi.agent.iaaa

import org.json.JSONObject
import java.util.Locale

object ToolLimitEnding {
    private val french = setOf("le", "la", "les", "un", "une", "des", "du", "de", "et", "est", "sont", "dans", "pour", "avec", "sur", "quel", "quelle", "quels", "quelles", "qui", "que", "quoi", "comment", "combien", "pourquoi", "vous", "nous", "je", "ce", "cette", "ces", "au", "aux", "en", "il", "elle", "pas", "d", "l")
    private val english = setOf("the", "a", "an", "of", "and", "is", "are", "in", "for", "with", "on", "what", "which", "who", "how", "why", "you", "we", "i", "this", "that", "these", "to", "it", "not", "was", "were", "do", "does")

    fun languageOf(question: String): String {
        if (question.any { it.isLetter() && Character.UnicodeScript.of(it.code) == Character.UnicodeScript.ARABIC }) return "ar"
        val words = Regex("[\\p{L}]+").findAll(question.lowercase(Locale.ROOT)).map { it.value }.toList()
        return if (words.count { it in french } > words.count { it in english }) "fr" else "en"
    }

    const val FINAL_INSTRUCTION = "Tool limit reached. Write the best final answer now from the pages already read, in the language of the owner's question, with citations; state plainly what could not be found."

    fun fallbackHeader(lang: String): String = when (lang) {
        "ar" -> "بحث جزئي فقط (%s). ما يلي مقتطفات غير متحقق منها من المصادر، وليس جوابًا نهائيًا."
        "fr" -> "Recherche partielle uniquement (%s). Les extraits de sources suivants ne sont pas vérifiés et ne constituent pas une réponse finale."
        else -> "Partial research only (%s). The following are unverified source extracts, not a final answer."
    }

    internal fun forModel(tool: String, output: String, limit: Int, question: String): String = when {
        output == "APPROVAL_REQUIRED_OR_DENIED" -> when (languageOf(question)) {
            "ar" -> "لم يُنفّذ الإجراء لأن الموافقة لم تُمنح."
            "fr" -> "L’action n’a pas été effectuée, faute d’autorisation."
            else -> "The action was not performed because approval was not given."
        }
        tool == "read_document" -> output // already bounded before the call; keep the typed coverage receipt
        else -> output.take(limit)
    }

    /** Preserve evidence without presenting raw tool output as a verified research conclusion. */
    fun partialAnswer(
        observations: List<ToolExecutionRecord>,
        rounds: Int,
        reason: String,
        permissions: Map<String, ToolPermission>,
        lang: String
    ): AgentAnswer {
        val evidence = observations.filter { it.success && permissions[it.name] == ToolPermission.READ_ONLY }
            .takeLast(5)
            .mapNotNull { record ->
                val safe = try {
                    val value = JSONObject(record.output)
                    when (record.name) {
                        "web_search" -> {
                            val rows = value.optJSONArray("results")
                            if (rows == null || rows.length() == 0) null else {
                                val items = (0 until minOf(rows.length(), 3)).mapNotNull { index ->
                                    val hit = rows.optJSONObject(index) ?: return@mapNotNull null
                                    val title = hit.optString("title").take(180)
                                    val url = hit.optString("url").take(500)
                                    if (title.isBlank() || !url.startsWith("https://")) null
                                    else "- " + title + ": " + url
                                }
                                items.joinToString("\n").takeIf { it.isNotBlank() }
                            }
                        }
                        "read_web_page" -> {
                            val url = value.optString("url")
                            val title = value.optString("title").take(180)
                            val excerpt = value.optString("text").take(600)
                            if (!url.startsWith("https://") || excerpt.isBlank()) null
                            else "Page: " + title + "\nSource: " + url.take(500) +
                                "\nExtract (unverified): " + excerpt
                        }
                        else -> null
                    }
                } catch (_: Exception) { null }
                safe
            }
        val note = fallbackHeader(lang).replace("%s", reason)
        val body = if (evidence.isEmpty()) "$note No usable research results were retrieved. Please retry with a narrower query."
                   else "$note\n\n" + evidence.joinToString("\n\n")
        return AgentAnswer(body, observations.toList(), rounds)
    }

}
