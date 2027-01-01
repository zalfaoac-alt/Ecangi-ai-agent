package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.diag.Advice
import org.ecangi.agent.iaaa.diag.Fault
import org.ecangi.agent.iaaa.diag.Incident
import org.ecangi.agent.iaaa.diag.ServiceRules
import org.ecangi.agent.iaaa.diag.ServiceState
import org.ecangi.agent.iaaa.diag.Stamp
import org.ecangi.agent.iaaa.diag.ToolFailureHistory

@Composable
internal fun healthServices(services: List<ServiceState>?) = Column {
    Text(tr("الخدمات التي يعتمد عليها Eagle"), style = MaterialTheme.typography.titleSmall)
    when {
        services == null -> Text(tr("تعذّرت قراءة سجل الخدمات الآن."), style = MaterialTheme.typography.bodySmall)
        services.isEmpty() -> Text(tr("لا خدمة مضافة بعد."), style = MaterialTheme.typography.bodySmall)
        else -> services.forEach { Text(HealthWords.service(it), style = MaterialTheme.typography.bodySmall) }
    }
}

/** The words of the health screen that are about him: which service works, what to do, what happened to a problem. */
internal object HealthWords {
    fun service(s: ServiceState): String {
        val last = if (s.worked > 0) " · " + tr("آخر مرة عملت: %s", Stamp.full(s.worked)) else ""
        return s.service.shown + ": " + when {
            ServiceRules.failing(s) -> tr("لا تعمل الآن. %s", fault(s.fault)) + last
            s.failures > 0 -> tr("فشل آخر طلب. %s", fault(s.fault)) + last
            s.worked > 0 -> tr("كانت تعمل عند آخر استخدام") + last
            else -> tr("لم تُستعمل بعد")
        }
    }

    private fun fault(f: Fault?): String = when (f) {
        Fault.KEY_REFUSED -> tr("المفتاح أو تسجيل الدخول مرفوض.")
        Fault.NO_BALANCE -> tr("الرصيد انتهى.")
        Fault.LIMIT -> tr("بلغت حدّ الطلبات.")
        Fault.SERVER -> tr("عطل عند الخدمة نفسها.")
        Fault.TIMEOUT -> tr("تأخر الردّ كثيراً.")
        Fault.UNREACHABLE -> tr("تعذّر الوصول إليها.")
        null -> ""
    }

    internal fun status(now: Incident.Status): String = when (now) {
        Incident.Status.VERIFIED_RESOLVED -> tr("ثبت أنه انتهى")
        Incident.Status.REOPENED -> tr("عاد بعد إصلاحه")
        Incident.Status.VERIFICATION_PENDING -> tr("إصدار جديد، بانتظار التأكد")
        Incident.Status.INSUFFICIENT_EVIDENCE -> tr("لا يمكن التأكد من انتهائه")
        Incident.Status.DETECTED -> tr("سُجّل")
        Incident.Status.TRIAGED -> tr("قيد الفحص")
        Incident.Status.FIX_PROPOSED -> tr("اقتُرح إصلاح له")
        Incident.Status.FIX_DEPLOYED -> tr("وصل إصلاح له في إصدار جديد")
    }

    fun title(i: Incident): String = ReportWords.of(i.title) + " · " + when (i.severity) {
        Incident.Severity.P0 -> tr("خطورة حرجة")
        Incident.Severity.P1 -> tr("خطورة عالية")
        Incident.Severity.P2 -> tr("خطورة متوسطة")
        Incident.Severity.P3 -> tr("خطورة خفيفة")
        Incident.Severity.P4 -> tr("للعلم فقط")
    }

    fun state(i: Incident): String = tr("%s · السبب: %s · تكررت %s×", status(i.status), when (i.cause) {
        Incident.Cause.CONFIRMED -> tr("مؤكد")
        Incident.Cause.PROBABLE -> tr("مرجّح")
        else -> tr("غير معروف")
    }, i.count)

    /** For whoever repairs Eagle; it keeps the words of the report. */
    fun technical(i: Incident): String =
        tr("تفاصيل للمصلّح: %s", "${i.severity} · ${i.component} · ${i.rule} · ${i.observed}")

    fun failure(group: ToolFailureHistory.Group, blocked: String): String =
        listOf(ReportWords.of(group.action.title), blocked.takeIf { group.code.blocked }, group.code.name, ReportWords.of(group.code.reason),
            ToolFailureHistory.safeBuild(group.build), "${group.count}×",
            tr("من %s إلى %s", Stamp.full(group.first), Stamp.full(group.last))).filterNotNull().joinToString(" · ")

    /** One line for each thing that happened to the problem, newest last. */
    fun story(i: Incident): List<String> = i.history.map { step ->
        status(step.status) + " · " + Stamp.full(step.at)
    }
}

/** What he can do about it, and what became of it so far. */
@Composable
internal fun incidentNotes(i: Incident) = Column {
    if (i.open) Text(tr("ما يمكنك فعله: %s", Advice.of(i)), style = MaterialTheme.typography.bodySmall)
    if (i.history.size > 1) HealthWords.story(i).forEach {
        Text(it, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodySmall)
    }
}

/** Problems proven gone, so that he sees what was corrected and when. */
@Composable
internal fun solvedIncidents(all: List<Incident>) = Column(Modifier.padding(top = 12.dp)) {
    val solved = all.filter { !it.open }.sortedByDescending { it.history.lastOrNull()?.at ?: it.lastSeen }
    if (solved.isNotEmpty()) Text(tr("مشكلات انتهت (%s)", solved.size), style = MaterialTheme.typography.titleSmall)
    solved.take(SOLVED_SHOWN).forEach { i ->
        Text(ReportWords.of(i.title), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall)
        incidentNotes(i)
    }
}

private const val SOLVED_SHOWN = 10
