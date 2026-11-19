package org.ecangi.agent.media

/** Only an explicit, direct duplicate-image cleanup command opens Android consent UI. */
object DuplicatePhotoIntent {
    private val action = Regex("(?i)\\b(delete|remove|trash|clean|cleanup)\\b|احذف|أحذف|امسح|نظف|نظّف|أزل")
    private val duplicates = Regex("(?i)\\b(duplicate|duplicates|identical)\\b|مكرر|مكررة|المكررة|المتطابقة|متطابق")
    private val photos = Regex("(?i)\\b(photo|photos|image|images|picture|pictures)\\b|صورة|صور|الصور")

    fun isOwnerCleanupRequest(prompt: String): Boolean {
        val raw = prompt.trim().take(4000)
        return action.containsMatchIn(raw) && duplicates.containsMatchIn(raw) &&
            photos.containsMatchIn(raw)
    }
}
