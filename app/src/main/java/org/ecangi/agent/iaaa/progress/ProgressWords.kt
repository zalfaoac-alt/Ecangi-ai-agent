package org.ecangi.agent.iaaa.progress

import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.progress.WorkLog.Kind

/** Pure: when he hears of running work, and the words, both out of the [WorkLog] alone. */
internal object ProgressWords {
    const val MINUTE = 60_000L
    /** An obstacle or an important find is told at once, but two of them together are one message. */
    private const val APART = MINUTE
    /** Before two parts are finished there is nothing to reckon a remaining time from. */
    private const val ENOUGH_TO_RECKON = 2

    fun due(state: WorkLog.State, now: Long, every: Long): Boolean {
        if (state.events.isEmpty() || state.closed) return false
        val last = state.said?.at
        return if (last == null) state.events.any { it.kind == Kind.PLANNED } || now - state.started >= every
        else now - last >= every || (now - last >= APART && state.events.any { it.at > last && urgent(it) })
    }

    private fun urgent(e: WorkLog.Event) = e.kind == Kind.BLOCKED || e.kind == Kind.CHANGED ||
        (e.kind == Kind.FOUND && e.major)

    fun message(title: String, state: WorkLog.State, now: Long): String {
        val planned = state.events.filter { it.kind == Kind.PLANNED }
        val done = done(state)
        val head = tr("%s، بعد %s.", short(title), minutes(now - state.started))
        if (state.said == null && planned.isNotEmpty() && done == 0) return (listOf(head, tr("بدأتُ، وهذه خطتي:")) +
            planned.map { "• " + short(it.text) } + tr("غيّر فيها ما تريد، وأنا أكمل.")).joinToString("\n")
        val since = state.said?.at ?: 0
        fun newest(kind: Kind) = state.events.lastOrNull { it.at > since && it.kind == kind }
        val found = state.events.filter { it.kind == Kind.FOUND && it.text.isNotBlank() }
        val best = found.lastOrNull { it.major } ?: found.lastOrNull()
        return listOfNotNull(head, unread(state), unkept(state),
            if (planned.isEmpty()) null else searched(state, done, planned.size),
            bestSoFar(best?.text, found.none { it.at > since } && state.said != null),
            newest(Kind.BLOCKED)?.let { tr("تعثّرتُ: %s", short(it.text)) },
            newest(Kind.CUT)?.let { tr("انقطع العمل ثم أكملتُه من حيث توقف.") },
            newest(Kind.CHANGED)?.let { tr("غيّرتُ الاتجاه كما طلبت: %s", short(it.text)) },
            doing(state), remaining(state, now)).joinToString("\n")
    }

    /** One line for the lasting notice. */
    fun line(state: WorkLog.State): String {
        val planned = state.events.count { it.kind == Kind.PLANNED }
        return listOfNotNull(if (planned == 0) null else searched(state, done(state), planned),
            doing(state)).joinToString(" ").ifEmpty { tr("العمل مستمر") }
    }

    /** A part that was searched and gave nothing is never counted as one that found something. */
    private fun searched(state: WorkLog.State, done: Int, planned: Int): String {
        val goals = state.events.filter { it.kind == Kind.PLANNED }.mapTo(HashSet()) { it.key }
        val fruitful = state.events.filter { it.kind == Kind.FOUND && it.key in goals }.distinctBy { it.key }.size
        return tr("بحثتُ في %s من %s نقاط، ووجدتُ ما يفيد في %s منها.", done, planned, fruitful)
    }

    private fun done(state: WorkLog.State): Int {
        val planned = state.events.filter { it.kind == Kind.PLANNED }.map { it.key }.toSet()
        return state.events.count { it.kind == Kind.CLOSED && it.key in planned }
    }

    private fun doing(state: WorkLog.State): String? = state.events.lastOrNull {
        it.kind == Kind.LOOKING || it.kind == Kind.READING || it.kind == Kind.WRITING
    }?.let {
        when (it.kind) {
            Kind.READING -> tr("أقرأ الآن: %s", short(it.text))
            Kind.WRITING -> tr("أكتب الخلاصة الآن.")
            else -> tr("أبحث الآن عن: %s", short(it.text))
        }
    }

    /** Only for the plan as it stands, from the time its finished parts really took. */
    private fun remaining(state: WorkLog.State, now: Long): String? {
        val done = done(state)
        val left = state.events.count { it.kind == Kind.PLANNED } - done
        if (done < ENOUGH_TO_RECKON || left <= 0 || state.events.last().kind == Kind.WRITING) return null
        return tr("الباقي من الخطة الحالية تقريباً %s.", minutes((now - state.started) / done * left))
    }

    fun minutes(millis: Long): String = when (val m = (millis + MINUTE / 2) / MINUTE) {
        0L -> tr("أقل من دقيقة")
        1L -> tr("دقيقة واحدة")
        2L -> tr("دقيقتين")
        in 3L..10L -> tr("%s دقائق", m)
        else -> tr("%s دقيقة", m)
    }

}

private const val LINE = 220

private fun short(text: String): String = text.replace(Regex("\\s+"), " ").trim().let {
    if (it.length <= LINE) it else it.take(LINE).substringBeforeLast(' ') + "…"
}

private fun bestSoFar(best: String?, old: Boolean): String = when {
    best == null -> tr("لم أجد بعد ما يجيب عن سؤالك.")
    old -> tr("لا جديد منذ آخر رسالة. الأهم حتى الآن (لم يُراجع بعد): %s", short(best))
    else -> tr("الأهم حتى الآن (لم يُراجع بعد): %s", short(best))
}

private fun unkept(state: WorkLog.State): String? = if (!state.unkept) null else
    tr("لم أستطع حفظ سجل هذا العمل على الهاتف، فقد لا يبقى ما وصلتُ إليه إن أُغلق Eagle.")

private fun unread(state: WorkLog.State): String? =
    if (state.lost) tr("تعذّرت قراءة سجل ما سبق من هذا العمل، فهذه الأرقام لما بعده فقط.") else null
