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
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.selfimprove.FailureLog
import org.ecangi.agent.iaaa.selfimprove.ImprovementProposals
import org.ecangi.agent.iaaa.selfimprove.ImprovementProposals.Status
import java.io.File

/** Pure text of one proposal card, tested on the JVM. */
internal fun proposalCardText(p: ImprovementProposals.Proposal, status: Status, arabic: Boolean): String = buildString {
    val card = if (arabic) ProposalArabic.of(p) else null
    appendLine(card?.problem ?: p.problem)
    if (p.evidence.isNotEmpty()) appendLine(tr("أمثلة: ") + p.evidence.joinToString(" | "))
    appendLine(tr("المقترح: ") + (card?.suggestion ?: p.suggestion))
    appendLine(tr("الخطورة: ") + (card?.risk ?: p.risk))
    append(tr("الحالة: ") + when (status) {
        Status.NEW -> tr("جديد")
        Status.APPROVED -> tr("موافق عليه")
        Status.LATER -> tr("لاحقاً")
        Status.REJECTED -> tr("مرفوض")
    })
}

internal fun emptyProposalsText(): String =
    tr("لا اقتراحات حالياً: تظهر هنا حين يتكرر الخطأ نفسه 3 مرات خلال أسبوعين.")

/** SI v1: the agent proposes, the owner decides. Approving copies a work order for the builder. */
@Composable
fun ProposalsScreen(onDismiss: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val clipboard = LocalClipboardManager.current
    val arabic = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language == "ar"
    val decisions = remember(context) { ImprovementProposals.Decisions(File(context.filesDir, "improvement_decisions.json")) }
    var version by remember { mutableStateOf(0) }
    val rows = remember(version) {
        decisions.visible(ImprovementProposals.from(FailureLog(File(context.filesDir, "improvement_log.json")).all()))
    }
    fun decide(p: ImprovementProposals.Proposal, status: Status) {
        val saved = runCatching { decisions.set(p.id, status) }.isSuccess
        if (!saved) Toast.makeText(context, tr("تعذّر حفظ القرار"), Toast.LENGTH_SHORT).show()
        else if (status == Status.APPROVED) {
            clipboard.setText(AnnotatedString(ImprovementProposals.workOrder(p)))
            Toast.makeText(context, tr("نُسخ أمر العمل"), Toast.LENGTH_SHORT).show()
        }
        version++
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("اقتراحات التحسين")) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                if (rows.isEmpty()) Text(emptyProposalsText())
                rows.forEach { (p, status) ->
                    Text(if (arabic) ProposalArabic.of(p).title else p.title,
                        style = MaterialTheme.typography.titleSmall)
                    Text(proposalCardText(p, status, arabic), style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { decide(p, Status.APPROVED) }, modifier = Modifier.weight(1f)) {
                            Text(if (status == Status.APPROVED) tr("نسخ") else tr("موافق"),
                                maxLines = 1)
                        }
                        TextButton(onClick = { decide(p, Status.LATER) },
                            modifier = Modifier.weight(1f)) { Text(tr("لاحقاً"), maxLines = 1) }
                        TextButton(onClick = { decide(p, Status.REJECTED) },
                            modifier = Modifier.weight(1f)) { Text(tr("رفض"), maxLines = 1) }
                    }
                    HorizontalDivider()
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("إغلاق")) } }
    )
}
