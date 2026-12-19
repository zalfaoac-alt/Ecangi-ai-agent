package org.ecangi.agent.cleanv2.components

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import org.ecangi.agent.iaaa.selfimprove.FailureLog
import org.ecangi.agent.iaaa.selfimprove.ImprovementProposals
import org.ecangi.agent.iaaa.selfimprove.ImprovementProposals.Status
import java.io.File

/** Pure text of one proposal card, tested on the JVM. */
internal fun proposalCardText(p: ImprovementProposals.Proposal, status: Status, arabic: Boolean? = null): String =
    if (arabic == true) arabicCardText(p, status) else englishCardText(p, status, bilingual = arabic == null)

private fun arabicCardText(p: ImprovementProposals.Proposal, status: Status): String = buildString {
    val card = ProposalArabic.of(p)
    appendLine(card.problem)
    if (p.evidence.isNotEmpty()) appendLine("أمثلة: " + p.evidence.joinToString(" | "))
    appendLine("المقترح: " + card.suggestion)
    appendLine("الخطورة: " + card.risk)
    append("الحالة: " + when (status) {
        Status.NEW -> "جديد"
        Status.APPROVED -> "موافق عليه"
        Status.LATER -> "لاحقاً"
        Status.REJECTED -> "مرفوض"
    })
}

private fun englishCardText(p: ImprovementProposals.Proposal, status: Status,
    bilingual: Boolean): String = buildString {
    appendLine(p.problem)
    if (p.evidence.isNotEmpty()) appendLine("Examples: " + p.evidence.joinToString(" | "))
    appendLine("Suggested: " + p.suggestion)
    appendLine("Risk: " + p.risk)
    append("Status: " + when (status) {
        Status.NEW -> if (bilingual) "new / جديد" else "new"
        Status.APPROVED -> if (bilingual) "approved / موافق عليه" else "approved"
        Status.LATER -> if (bilingual) "later / لاحقاً" else "later"
        Status.REJECTED -> if (bilingual) "rejected / مرفوض" else "rejected"
    })
}

internal fun emptyProposalsText(): String =
    "لا اقتراحات حالياً: تظهر هنا حين يتكرر الخطأ نفسه 3 مرات خلال أسبوعين.\n" +
        "No proposals yet: they appear when the same failure repeats 3 times in two weeks."

/** SI v1: the agent proposes, the owner decides. Approving copies a work order for the builder. */
@Composable
fun ProposalsScreen(onDismiss: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val clipboard = LocalClipboardManager.current
    val arabic = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language == "ar"
    fun say(ar: String, en: String) = if (arabic) ar else en
    val decisions = remember(context) { ImprovementProposals.Decisions(File(context.filesDir, "improvement_decisions.json")) }
    var version by remember { mutableStateOf(0) }
    val rows = remember(version) {
        decisions.visible(ImprovementProposals.from(FailureLog(File(context.filesDir, "improvement_log.json")).all()))
    }
    fun decide(p: ImprovementProposals.Proposal, status: Status) {
        val saved = runCatching { decisions.set(p.id, status) }.isSuccess
        if (!saved) Toast.makeText(context, say("تعذّر حفظ القرار", "Could not save the " +
            "decision"), Toast.LENGTH_SHORT).show()
        else if (status == Status.APPROVED) {
            clipboard.setText(AnnotatedString(ImprovementProposals.workOrder(p)))
            Toast.makeText(context, say("نُسخ أمر العمل", "Work order copied"), Toast.LENGTH_SHORT).show()
        }
        version++
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(say("اقتراحات التحسين", "Improvements")) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                if (rows.isEmpty()) Text(say("لا اقتراحات حالياً: تظهر هنا حين يتكرر الخطأ نفسه 3 مرات خلال " +
                    "أسبوعين.", "No proposals yet: they appear when the same failure repeats 3 times in two weeks."))
                rows.forEach { (p, status) ->
                    Text(if (arabic) ProposalArabic.of(p).title else p.title,
                        style = MaterialTheme.typography.titleSmall)
                    Text(proposalCardText(p, status, arabic), style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { decide(p, Status.APPROVED) }, modifier = Modifier.weight(1f)) {
                            Text(if (status == Status.APPROVED) say("نسخ", "Copy") else say("موافق", "Approve"),
                                maxLines = 1)
                        }
                        TextButton(onClick = { decide(p, Status.LATER) },
                            modifier = Modifier.weight(1f)) { Text(say("لاحقاً", "Later"), maxLines = 1) }
                        TextButton(onClick = { decide(p, Status.REJECTED) },
                            modifier = Modifier.weight(1f)) { Text(say("رفض", "Reject"), maxLines = 1) }
                    }
                    HorizontalDivider()
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(say("إغلاق", "Close")) } }
    )
}
