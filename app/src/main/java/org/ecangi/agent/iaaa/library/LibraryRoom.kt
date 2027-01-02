package org.ecangi.agent.iaaa.library

import android.content.Context
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.Formats
import org.ecangi.agent.iaaa.notice.Notice
import org.ecangi.agent.iaaa.notice.NoticeKind
import org.ecangi.agent.iaaa.notice.NoticePlace
import org.ecangi.agent.iaaa.notice.Notices
import org.ecangi.agent.iaaa.perf.PhoneRoom

/**
 * When the phone runs short, Eagle says what could go and how much room it gives. It only proposes: nothing leaves the
 * library before he agrees, and the library itself has no upper limit.
 */
internal object LibraryRoom {
    /** [PAGES]: the texts of the pages go, report and quotes stay. [OLD]: the whole research goes to the trash. */
    enum class Way { PAGES, OLD }

    data class Offer(val way: Way, val ids: Set<String>, val chars: Long)

    private const val DAY = 86_400_000L
    private const val PAGES_AFTER = 90 * DAY
    private const val OLD_AFTER = 365 * DAY
    private const val SHORT = 1024L * 1024 * 1024
    private const val WORTH = 20L * 1024 * 1024
    private const val AGAIN = 30 * DAY
    private const val PREFS = "eagle_library"
    private const val ASKED = "asked_room"

    /** Pure: what nobody opened for a long time, the smallest loss first. */
    fun offers(rows: List<LibraryRow>, now: Long): List<Offer> {
        fun idle(row: LibraryRow, time: Long) = now - maxOf(row.at, row.usedAt) >= time
        val pages = rows.filter { it.pageChars > 0 && idle(it, PAGES_AFTER) }
        val old = rows.filter { it.uses == 0 && idle(it, OLD_AFTER) }
        return listOf(Offer(Way.PAGES, pages.ids(), pages.sumOf { it.pageChars.toLong() }),
            Offer(Way.OLD, old.ids(), old.sumOf { it.size })).filter { it.ids.isNotEmpty() }
    }

    /** Pure: is it time to ask him? Only when room is really short and the library is a part of the reason. */
    fun asks(free: Long, bytes: Long, askedAt: Long, now: Long): Boolean =
        free < SHORT && bytes > WORTH && (askedAt == 0L || askedAt > now || now - askedAt >= AGAIN)

    fun agreed(library: ResearchLibrary, offer: Offer) =
        if (offer.way == Way.PAGES) library.dropPages(offer.ids) else library.trash(offer.ids)

    fun size(bytes: Long): String = (bytes / (1024.0 * 1024)).let { mb ->
        if (mb < 1) tr("أقل من 1 ميغابايت") else tr("%s ميغابايت", Formats.show("%,d".format(java.util.Locale.US,
            mb.toLong()))) }

    /** After a timed copy. The notice opens the library, where he decides. */
    fun askIfShort(context: Context, now: Long = System.currentTimeMillis()) {
        val library = ResearchLibrary.of(context)
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val bytes = library.bytes()
        if (!asks(PhoneRoom.free(context.filesDir), bytes, prefs.getLong(ASKED, 0), now) || offers(library.all(), now)
            .isEmpty()) return
        val said = Notices.post(context, Notice(NoticeKind.BACKUP, "library-room", tr("مساحة الهاتف تضيق"),
            tr("مكتبة بحوثي تأخذ %s. أستطيع تنظيف ما لم تستعمله منذ زمن إذا وافقت. لن أحذف شيئاً قبل ذلك.",
                size(bytes)),
            NoticePlace.LIBRARY, occasion = (now / AGAIN).toString()))
        if (said.delivered) prefs.edit().putLong(ASKED, now).apply()
    }

    private fun List<LibraryRow>.ids() = mapTo(HashSet()) { it.id }
}
