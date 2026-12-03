package org.ecangi.agent.iaaa.cognitive

/** Local owner-only check before a selected attachment can be decoded or sent for vision. */
internal object AttachmentRequest {
    enum class Decision { READ, IGNORE, MISMATCH }

    private val ignore = Regex(
        """(?iu)\b(?:ignore|do not (?:read|open|use)|don['’]t (?:read|open|use))\s+(?:(?:the|this|that)\s+)?(?:attachment|attached|uploaded)\b|""" +
            """\b(?:ignorez?|n['’]utilise pas|ne (?:lis|regarde) pas)\b[^.!؟\n]{0,24}\b(?:pièce jointe|document joint)\b|""" +
            """(?:تجاهل|تجاهلي|لا (?:تقرأ|تفتح|تستخدم)|ما (?:تقرأ|تقرا|تفتح|تستعمل)|مش قصدي)[^.!؟\n]{0,26}(?:المرفق|المرفقة|الملف اللي رفق)|""" +
            """\b(?:tjahel|ma (?:ta2ra|te2ra|testa3mil|tefta7)|mesh 2asde)\b[^.!؟\n]{0,32}\b(?:attachment|file|merfa2[ae]?)\b"""
    )
    private val file = Regex(
        """(?iu)(?<![\p{L}\p{N}_.-])[\p{L}\p{N}_.-]+\.(?:pdf|txt|docx|xlsx|csv|json|md|html|tsv|yaml|xml|pptx|jpg|jpeg|png|webp|mp3|wav|m4a)(?![\p{L}\p{N}_.-])"""
    )

    fun decide(question: String, selected: String): Decision {
        // Check a named mismatch first so a request to ignore the wrong attachment does not suppress clarification.
        val named = file.findAll(question).map { it.value }.toList()
        val explicitlySelected = Regex(
            """(?iu)(?<![\p{L}\p{N}_.-])${Regex.escape(selected)}(?![\p{L}\p{N}_.-])"""
        ).containsMatchIn(question)
        val words = selected.substringBeforeLast('.').replace(Regex("[-_]+"), " ").trim()
        val negatesSelection = words.isNotEmpty() && Regex(
            """(?iu)(?:not (?:the )?|pas (?:le |la |l')?|ليس |مش )${Regex.escape(words)}(?!\p{L})"""
        ).containsMatchIn(question)
        if (negatesSelection || named.isNotEmpty() && !explicitlySelected) return Decision.MISMATCH
        return if (ignore.containsMatchIn(question)) Decision.IGNORE else Decision.READ
    }
}
