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
internal fun proposalCardText(p: ImprovementProposals.Proposal, status: Status): String = buildString {
    appendLine(p.problem)
    if (p.evidence.isNotEmpty()) appendLine("Examples: " + p.evidence.joinToString(" | "))
    appendLine("Suggested: " + p.suggestion)
    appendLine("Risk: " + p.risk)
    append("Status: " + when (status) {
        Status.NEW -> "new / جديد"
        Status.APPROVED -> "approved / موافق عليه"
        Status.LATER -> "later / لاحقاً"
        Status.REJECTED -> "rejected / مرفوض"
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
    val decisions = remember(context) { ImprovementProposals.Decisions(File(context.filesDir, "improvement_decisions.json")) }
    var version by remember { mutableStateOf(0) }
    val rows = remember(version) {
        decisions.visible(ImprovementProposals.from(FailureLog(File(context.filesDir, "improvement_log.json")).all()))
    }
    fun decide(p: ImprovementProposals.Proposal, status: Status) {
        runCatching { decisions.set(p.id, status) }
        if (status == Status.APPROVED) {
            clipboard.setText(AnnotatedString(ImprovementProposals.workOrder(p)))
            Toast.makeText(context, "نُسخ أمر العمل / Work order copied", Toast.LENGTH_SHORT).show()
        }
        version++
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("اقتراحات التحسين / Improvements") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                if (rows.isEmpty()) Text(emptyProposalsText())
                rows.forEach { (p, status) ->
                    Text(p.title, style = MaterialTheme.typography.titleSmall)
                    Text(proposalCardText(p, status), style = MaterialTheme.typography.bodySmall)
                    Column {
                        TextButton(onClick = { decide(p, Status.APPROVED) }) {
                            Text(if (status == Status.APPROVED) "نسخ / Copy" else "موافق / Approve")
                        }
                        TextButton(onClick = { decide(p, Status.LATER) }) { Text("لاحقاً / Later") }
                        TextButton(onClick = { decide(p, Status.REJECTED) }) { Text("رفض / Reject") }
                    }
                    HorizontalDivider()
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("إغلاق / Close") } }
    )
}
