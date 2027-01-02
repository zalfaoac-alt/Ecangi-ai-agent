package org.ecangi.agent.iaaa.watch

import android.content.Context
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.notice.Notice
import org.ecangi.agent.iaaa.notice.NoticeKind
import org.ecangi.agent.iaaa.notice.NoticeOutcome
import org.ecangi.agent.iaaa.notice.NoticePlace
import org.ecangi.agent.iaaa.notice.Notices

/** What he hears of a watched subject: the first state, a change that matters, or that it cannot be seen. */
internal object WatchNotices {
    private const val TITLE = 60

    fun words(step: Watch.Step): Pair<String, String>? {
        val w = step.watch
        val title = w.subject.take(TITLE)
        return when (step.say) {
            Watch.Say.NOTHING -> null
            Watch.Say.FIRST -> title to tr("بدأتُ المراقبة. الحال الآن: %s", w.known?.words.orEmpty())
            Watch.Say.CHANGE -> title to step.news
            Watch.Say.CANNOT_SEE -> title to (tr("حاولتُ %s مرات ولم أستطع رؤية الحال الآن. سأواصل المحاولة.",
                w.misses) +
                (w.known?.let { " " + tr("آخر ما رأيته: %s", it.words) } ?: ""))
            Watch.Say.ENDED -> title to (tr("انتهت مدة المراقبة.") +
                (w.known?.let { " " + tr("آخر ما رأيته: %s", it.words) } ?: ""))
        }
    }

    /** False = Android refused the notice; a kind he switched off himself counts as settled. */
    fun say(context: Context, step: Watch.Step): Boolean {
        val (title, text) = words(step) ?: return true
        return Notices.post(context, Notice(NoticeKind.WATCH, "watch-" + step.watch.id, title, text, NoticePlace.WATCH,
            step.watch.id,
            occasion = step.watch.lookedAt.toString())).outcome != NoticeOutcome.BLOCKED
    }
}
