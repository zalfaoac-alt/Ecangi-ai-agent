package org.ecangi.agent.iaaa.cite

/**
 * "ترجم السيرة الذاتية إلى الإنجليزية": the answer is the owner's own text in another language, not a claim
 * about the world. Quote-checking and the revision round do not apply; the revision had turned an English
 * translation back into the document's Arabic.
 */
object TranslationRequest {
    private val ASK = Regex("(?i)(?:ترجم|ترجمي|ترجمة|ترجمه|translate|translation|tradui|traduction|traduire)")

    fun isRequest(question: String): Boolean = ASK.containsMatchIn(question)
}
