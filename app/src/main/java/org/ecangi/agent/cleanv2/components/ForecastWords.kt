package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.diag.Stamp
import org.ecangi.agent.iaaa.foresight.Forecast
import org.ecangi.agent.iaaa.foresight.ForecastMind
import org.ecangi.agent.iaaa.foresight.ForecastScore

/** Pure: what he reads of a forecast and of how good they were. */
internal object ForecastWords {
    fun lines(f: Forecast): List<String> = listOfNotNull(
        tr("الاحتمال: %s%، قيل في %s", ForecastScore.percent(f.chance), Stamp.full(f.said)),
        if (f.estimates.size in 1 until ForecastMind.VIEWS) tr(
            "بُني على %s من %s آراء فقط؛ الباقي لم يصل.", f.estimates.size, ForecastMind.VIEWS) else null,
        f.earlier.lastOrNull()?.let { tr("كان قبلها: %s%", ForecastScore.percent(it.chance)) },
        tr("يُحسم في: %s", f.decides),
        f.reasonsFor.firstOrNull()?.let { tr("معه: %s", it) }, f.reasonsAgainst.firstOrNull()
            ?.let { tr("ضده: %s", it) },
        f.wouldChange.ifEmpty { null }?.let { tr("يغيّر رأيي: %s", it) },
        when (f.end) {
            Forecast.End.OPEN -> null
            Forecast.End.YES -> tr("حدث.") + " " + f.proof
            Forecast.End.NO -> tr("لم يحدث.") + " " + f.proof
            Forecast.End.UNCLEAR -> tr("لم أجد ما يثبت النتيجة.")
        })

    fun score(s: ForecastScore): String =
        if (!s.known) tr("لا أعرف دقتي بعد: حُسم %s توقعات، وأحتاج إلى %s.", s.decided, ForecastScore.ENOUGH)
        else tr("الخطأ في %s توقعات محسومة: %s. الأقل أدق، ومن يقول دائماً خمسين بالمئة يأخذ 0.25.", s.decided,
            String.format(java.util.Locale.ROOT, "%.2f", s.miss)) +
            s.bands.joinToString("") { "\n" + tr("حين قلتُ نحو %s%، حدث %s% منها.", it.saidPercent,
                it.happenedPercent) }
}
