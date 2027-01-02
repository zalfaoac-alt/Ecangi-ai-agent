package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.diag.Stamp
import org.ecangi.agent.iaaa.library.LibraryBackup
import org.ecangi.agent.iaaa.library.LibraryCopies
import org.ecangi.agent.iaaa.library.LibraryRoom

/** What he reads about the library's copies: pure words, tested apart from the screen. */
internal object LibraryCopyWords {
    fun state(s: LibraryCopies.State): String = when {
        s.trouble == LibraryCopies.Trouble.NO_CREDENTIAL ->
            tr("لا نسخة للمكتبة بعد: ضع أولاً كلمة سر للنسخ من «الذاكرة والنسخ الاحتياطي».")
        s.trouble == LibraryCopies.Trouble.PHONE_FULL -> tr("لم تكتمل آخر نسخة لأن المكان ممتلئ. آخر نسخة سليمة باقية.")
        s.trouble == LibraryCopies.Trouble.FAILED -> tr("لم تكتمل آخر نسخة. آخر نسخة سليمة باقية، وسأحاول من جديد.")
        s.okAt == 0L -> tr("لم تُنسخ المكتبة بعد. تُنسخ وحدها كل 12 ساعة.")
        s.outside -> tr("آخر نسخة: %s، في المجلد الذي اخترته. عدد ملفاتها: %s.", Stamp.full(s.okAt), s.parts)
        else -> tr("آخر نسخة: %s، لكنها داخل Eagle فقط وتضيع إذا حُذف التطبيق. اختر مجلداً من «الذاكرة والنسخ الاحتياطي».", Stamp.full(s.okAt))
    }

    fun proven(at: Long): String = if (at == 0L) tr("لم تُجرَّب استعادتها بعد.") else
        tr("جُرّبت استعادتها كاملة: %s", Stamp.full(at))

    fun trial(proven: Int, all: Int): String =
        if (all == 0) tr("لا بحوث في المكتبة بعد، فلا شيء يُجرَّب الآن.")
        else if (proven == all) tr("التجربة ناجحة: عادت كل البحوث (%s) حرفاً بحرف.", all)
        else tr("عاد %s من %s. اضغط «انسخ الآن» ثم جرّب من جديد، وتأكد من كلمة السر.", proven, all)

    fun restored(r: LibraryBackup.Restored?): String = when {
        r == null -> tr("لا نسخة مكتبة هنا تُفتح بهذه الكلمة.")
        r.partial -> tr("النسخة ناقصة: بعض ملفاتها ليس في هذا المكان. عاد %s من البحوث، وكان %s معك أصلاً.", r.added,
            r.known)
        r.damaged > 0 -> tr("عاد %s من البحوث، وكان %s معك أصلاً، و%s من الملفات تالف لم يُفتح.", r.added, r.known,
            r.damaged)
        else -> tr("عاد %s من البحوث، وكان %s معك أصلاً.", r.added, r.known)
    }

    fun offer(o: LibraryRoom.Offer): String = when (o.way) {
        LibraryRoom.Way.PAGES -> tr("حذف نصوص صفحات لم تُستعمل منذ 3 أشهر (%s بحث، %s). تبقى التقارير واقتباساتها.",
            o.ids.size, LibraryRoom.size(o.chars))
        LibraryRoom.Way.OLD -> tr("نقل بحوث لم تُفتح منذ سنة إلى السلة (%s بحث، %s).", o.ids.size, LibraryRoom.size(
            o.chars))
    }
}
