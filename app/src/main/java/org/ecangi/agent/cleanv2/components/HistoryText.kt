package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.ChatSession

/** Labels of the pin and archive controls in the owner's language (ar / en / fr). */
internal object HistoryText {
    private fun pick(lang: String, ar: String, en: String, fr: String) =
        when (lang) { "ar" -> ar; "fr" -> fr; else -> en }

    fun pin(lang: String, pinned: Boolean) =
        if (pinned) pick(lang, "إلغاء التثبيت", "Unpin", "Détacher") else pick(lang, "تثبيت", "Pin", "Épingler")

    fun archive(lang: String, archived: Boolean) =
        if (archived) pick(lang, "إلغاء الأرشفة", "Unarchive", "Désarchiver")
        else pick(lang, "أرشفة", "Archive", "Archiver")

    fun archiveSwitch(lang: String, showingArchive: Boolean) =
        if (showingArchive) pick(lang, "عرض المحادثات", "Show chats", "Voir les discussions")
        else pick(lang, "عرض الأرشيف", "Show archive", "Voir les archives")

    fun title(lang: String, trash: Boolean, archive: Boolean) = when {
        trash -> pick(lang, "سلة المحادثات", "Chat trash", "Corbeille")
        archive -> pick(lang, "أرشيف المحادثات", "Archived chats", "Discussions archivées")
        else -> pick(lang, "المحادثات السابقة", "Past chats", "Discussions précédentes")
    }

    /** A pinned chat shows a pin mark before its title. */
    fun titled(session: ChatSession) = if (session.pinned) "📌 " + session.title else session.title
}
