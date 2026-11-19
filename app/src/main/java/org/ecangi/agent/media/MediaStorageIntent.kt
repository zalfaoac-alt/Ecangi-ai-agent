package org.ecangi.agent.media

/** Owner explicitly asks to inspect or clean media, not arbitrary file commands. */
object MediaStorageIntent {
    private val inspect = Regex("(?i)\\b(clean|cleanup|review|manage|delete|remove|large|big|storage|free space)\\b|نظف|نظّف|إدارة|ادارة|احذف|امسح|كبيرة|كبير|مساحة|تفريغ")
    private val media = Regex("(?i)\\b(photo|photos|video|videos|gallery|media)\\b|صور|الصور|الفيديو|فيديو|الاستديو|المعرض")
    fun isOwnerReviewRequest(command: String): Boolean =
        inspect.containsMatchIn(command) && media.containsMatchIn(command)
}
