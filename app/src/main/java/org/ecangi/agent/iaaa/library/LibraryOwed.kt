package org.ecangi.agent.iaaa.library

import android.content.Context
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.notice.Notice
import org.ecangi.agent.iaaa.notice.NoticeKind
import org.ecangi.agent.iaaa.notice.NoticePlace
import org.ecangi.agent.iaaa.notice.Notices
import org.ecangi.agent.iaaa.perf.PhoneRoom

/**
 * Researches the phone could not keep. Each waits while Eagle is open and is tried again with the next research, with
 * every timed copy and when he opens the library; he is told at once, and the library names what is still missing.
 */
internal class LibraryOwed(private val names: Names, private val tell: (question: String, full: Boolean) -> Unit) {
    /** What is missing, by its question, also after Eagle was closed: then only the chat still holds the answer. */
    interface Names {
        fun read(): Map<String, String>
        fun save(all: Map<String, String>)
    }

    private val waiting = LinkedHashMap<String, Pair<LibraryItem, List<LibraryPage>>>()

    @Synchronized fun keep(library: ResearchLibrary, kept: Pair<LibraryItem, List<LibraryPage>>): Boolean {
        retry(library)
        val id = kept.first.id
        val failure = runCatching { check(library.keep(kept.first, kept.second)) }.exceptionOrNull()
        if (failure == null) {
            waiting -= id
            if (id in names.read()) names.save(names.read() - id)
            return true
        }
        val told = id in names.read()
        waiting[id] = kept
        names.save(names.read() + (id to kept.first.question))
        if (!told) tell(kept.first.question, PhoneRoom.isFull(failure))
        return false
    }

    /** What still could not be kept, by its question. */
    @Synchronized fun retry(library: ResearchLibrary): Collection<String> {
        waiting.values.toList().filter { (item, pages) -> runCatching { library.keep(item, pages) }.getOrDefault(
            false) }
            .map { it.first.id }.let { done -> if (done.isNotEmpty()) { waiting -= done.toSet()
                names.save(names.read() - done.toSet()) } }
        return names.read().values
    }

    /** He has read it: what only the chat still holds is no longer named. What waits goes on waiting. */
    @Synchronized fun seen() = names.save(names.read().filterKeys { it in waiting })

    companion object {
        private const val PREFS = "eagle_library"
        private const val KEY = "owed"
        @Volatile private var one: LibraryOwed? = null

        fun of(context: Context): LibraryOwed = one ?: synchronized(this) {
            one ?: LibraryOwed(Saved(context.applicationContext)) { question, full ->
                Notices.post(context.applicationContext, Notice(NoticeKind.BACKUP, "library-owed",
                    tr("بحث لم يُحفظ في المكتبة"),
                    (if (full) tr("الهاتف ممتلئ، فلم أحفظ: %s", question.take(SHOWN)) else
                        tr("تعذّر حفظ: %s", question.take(SHOWN))) + " " +
                        tr("جوابه باقٍ في المحادثة، وسأحاول حفظه من جديد."), NoticePlace.LIBRARY))
            }.also { one = it }
        }

        fun keep(context: Context, kept: Pair<LibraryItem, List<LibraryPage>>): Boolean =
            runCatching { of(context).keep(ResearchLibrary.of(context), kept) }.getOrDefault(false)

        private const val SHOWN = 120
    }

    private class Saved(private val context: Context) : Names {
        private fun prefs() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        override fun read(): Map<String, String> = runCatching {
            org.json.JSONObject(prefs().getString(KEY, null) ?: "{}").let {
                o -> o.keys().asSequence().associateWith { o.getString(it) } }
        }.getOrDefault(emptyMap())
        override fun save(all: Map<String, String>) { prefs().edit().putString(KEY, org.json.JSONObject(all).toString())
            .apply() }
    }
}
