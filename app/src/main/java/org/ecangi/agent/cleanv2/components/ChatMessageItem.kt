package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.rememberMainScope
import org.ecangi.agent.cleanv2.offMain
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import org.ecangi.agent.iaaa.Formats
import org.ecangi.agent.cleanv2.SendPlan

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.SourceLedger
import kotlinx.coroutines.launch
import org.ecangi.agent.R
import androidx.compose.ui.res.stringResource
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.ecangi.agent.iaaa.cite.CitedExport
import org.ecangi.agent.iaaa.cite.MarkdownHtml
import org.ecangi.agent.iaaa.cite.MarkdownLite
import org.ecangi.agent.iaaa.cite.NumberDirection
import org.ecangi.agent.iaaa.cite.VerificationCodec

/** verification: the encoded check result of a research answer (VerificationCodec); kept with the message. */
data class ChatMessage(val role: String, val content: String, val timestamp: Long = System.currentTimeMillis(),
                       val verification: String? = null, val rawReply: String? = null,
                       val unverifiedLabel: String? = null,
                       /** The file the owner attached to this message (shown as a picture or a file chip). */
                       val attachment: String? = null,
                       /**
                        * Files Eagle saved while making this reply, shown as cards inside it (owner's choice, Dec 10
                        * 2026).
                        */
                       val outputs: List<String> = emptyList(), val localConnectorResult: Boolean = false,
                       val achievedLevel: String? = null,
                       /** The second file of this message and those after it; the first one stays in [attachment]. */
                       val moreAttachments: List<String> = emptyList(),
                       /** The background research this reply started, or whose report it is ([ResearchReports]). */
                       val research: String? = null,
                       /** The running work this message reports on: where it has got to, not an answer. */
                       val progress: String? = null) {
    val attachments: List<String> get() = listOfNotNull(attachment) + moreAttachments
}

internal fun isUserMessage(message: ChatMessage): Boolean = message.role == "user"

/** Android's share sheet (WhatsApp, e-mail, Notes…) with the answer as plain text. */
internal fun shareText(context: android.content.Context, text: String) {
    val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
        .putExtra(android.content.Intent.EXTRA_TEXT, text)
    context.startActivity(android.content.Intent.createChooser(send, null).addFlags(
        android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
}
internal fun shouldShowTimestamp(allowed: Boolean) = allowed
internal fun visibleEvidence(lines: List<AnswerSourceFlow.Line>) = lines
    .filter { it.type != "calc" }.joinToString("\n") { it.text }

/** Export includes only ledger URLs, never model-invented links or fetched page bodies. */
internal fun buildEvidenceExport(
    lines: List<AnswerSourceFlow.Line>?, fallback: String,
    urls: Map<String, String>
): String {
    if (lines == null) return tr("النوع: غير موثّق\nالنص: %s\nالسبب: no_structured_evidence", fallback)
    return lines.mapIndexed { index, line ->
        buildString {
            append(tr("#%s\nالنوع: %s\n", index + 1, line.type))
            append(tr("النص: %s\n", line.text))
            append(tr("الحالة: %s\n", if (line.status == AnswerSourceFlow.Status.SUPPORTED) tr("مدعوم") else
                tr("غير موثّق")))
            append(tr("الاقتباس: %s\n", line.quote ?: tr("غير متوفر")))
            append(tr("المصدر: %s\n", line.sourceId ?: tr("غير متوفر")))
            append(tr("الرابط: %s\n", line.sourceId?.let { urls[it] } ?: tr("غير متوفر")))
            if (line.type == "calc") append(tr("العملية: %s\nالنتيجة: %s\n", line.expression, line.result))
            if (line.type == "analysis") append("basis (0-based): ${line.basis.joinToString(", ")}\n")
            append(tr("سبب الرفض: %s", line.reason ?: tr("لا يوجد")))
        }
    }.joinToString("\n\n")
}

/** "Copy with sources" exists only where the answer has sources. */
internal fun hasSources(cited: CitedAnswerVerifier.Result?, lines: List<AnswerSourceFlow.Line>?): Boolean =
    cited?.validCitations?.isNotEmpty() == true || lines.orEmpty().any { it.sourceId != null }

/** The links of the sources, opened away from the screen's thread: the record grows with every page read. */
private suspend fun sourceUrls(app: android.content.Context, temporary: Boolean): Map<String, String> =
    offMain {
        runCatching {
            val ledger = if (temporary) org.ecangi.agent.cleanv2.TemporaryChat.ledger(app) else SourceLedger(app.filesDir)
            ledger.list().associate { it.sourceId to it.url }
        }.getOrDefault(emptyMap())
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChatMessageItem(message: ChatMessage,
                    sourceLines: List<AnswerSourceFlow.Line>? = null,
                    cited: CitedAnswerVerifier.Result? = null,
                    showTimestamp: Boolean = true,
                    onRetry: (() -> Unit)? = null,
                    onRegenerate: (() -> Unit)? = null,
                    onEdit: (() -> Unit)? = null, temporary: Boolean = false, retryStatus: String? = null) {
    val isUser = isUserMessage(message)
    // Labels must survive a screen rebuild: fall back to the result saved with the message.
    val saved = remember(message) { if (cited == null) VerificationCodec.decode(message.verification) else null }
    val shown = cited ?: saved
    val verificationLost = !isUser && shown == null && message.verification != null
    val visibleContent = if (isUser) message.content else
        sourceLines?.let(::visibleEvidence) ?: MarkdownLite.plain(Formats.show(VisualBlock.inWords(message.content), FormatChoice.style))
    var selectedQuote by remember(message) { mutableStateOf<AnswerSourceFlow.Line?>(null) }
    var selectedAnalysis by remember(message) { mutableStateOf<AnswerSourceFlow.Line?>(null) }
    // Owner's rule (Dec 12 2026): times always in English ("11:05 PM"), whatever the phone's language.
    val time = Formats.formatter("h:mm a", FormatChoice.style)
        .format(java.time.Instant.ofEpochMilli(message.timestamp).atZone(java.time.ZoneId.systemDefault()))
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val urls by produceState(emptyMap<String, String>(), context, sourceLines, shown, temporary) {
        value = if (sourceLines == null && shown == null) emptyMap() else sourceUrls(context.applicationContext, temporary)
    }
    val scope = rememberMainScope()
    val copy: () -> Unit = {
        if (isUser || sourceLines != null) clipboard.setText(AnnotatedString(visibleContent))
        else context.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(
            android.content.ClipData.newHtmlText("Eagle", visibleContent,
                MarkdownHtml.of(Formats.show(VisualBlock.inWords(message.content), FormatChoice.style), isRightToLeft(message.content))))
        Toast.makeText(context, tr("تم النسخ"), Toast.LENGTH_SHORT).show()
    }
    val copyEvidence: () -> Unit = {
        scope.launch {
            val links = urls.ifEmpty { sourceUrls(context.applicationContext, temporary) }
            clipboard.setText(AnnotatedString(if (shown != null) CitedExport.build(shown, links)
                else buildEvidenceExport(sourceLines, visibleContent, links)))
            Toast.makeText(context, tr("تم النسخ مع المصادر"), Toast.LENGTH_SHORT).show()
        }
    }

    if (isUser) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            Box(Modifier.widthIn(max = 300.dp)
                .clip(RoundedCornerShape(20.dp, 20.dp, 4.dp, 20.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant).padding(16.dp)) {
                Column {
                message.attachments.forEach {
                    AttachmentThumb(it, if (message.moreAttachments.isEmpty()) 160 else 96)
                    Spacer(Modifier.height(8.dp))
                }
                plainCopy { SelectionContainer {
                    Text(NumberDirection.keep(message.content), color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content),
                        // His question is a heading for the screen reader: it jumps from question to question.
                        modifier = Modifier.semantics { heading(); stateDescription = tr("سؤالك") })
                } }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onRetry != null) {
                    Text(retryStatus ?: SendPlan.notSentLabel(message.content), color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.labelSmall, modifier = Modifier.announced())
                    TextButton(onClick = onRetry) { Text(SendPlan.retryLabel(message.content)) }
                }
                if (shouldShowTimestamp(showTimestamp)) Text(time, maxLines = 1, softWrap = false,
                    style = MaterialTheme.typography.labelSmall.copy(textDirection = TextDirection.Ltr),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                IconButton(onClick = copy, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.ContentCopy, tr("نسخ"), Modifier.size(18.dp))
                }
                answerVersionSwitch()
                // Edit: the text (and its file) go back into the message box; the earlier exchange stays as a version.
                if (onEdit != null) IconButton(onClick = onEdit, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.Edit, tr("تعديل وإعادة إرسال"), Modifier.size(18.dp))
                }
            }
        }
    } else {
        // An Arabic answer is laid out right to left as a whole: text, lists, tables, sources and buttons.
        val rtl = remember(message.content) { isRightToLeft(message.content) }
        CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.Start) {
            // Envelope answers and plain replies are drawn as Markdown: tables, lists, bold, inline [n].
            if (message.unverifiedLabel != null) {
                RichMarkdown(message.content)
                Text(message.unverifiedLabel, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall.copy(textDirection = TextDirection.Content))
            } else if (shown != null) CitedAnswerView(shown, urls)
            else if (sourceLines == null) {
                RichMarkdown(message.content)
                if (verificationLost) Text(stringResource(R.string.label_verification_unavailable),
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
            }
            else Column {
                sourceLines.filter { it.type != "calc" }.forEach { line ->
                    when {
                        line.type == "analysis" && line.status == AnswerSourceFlow.Status.SUPPORTED -> {
                            Column(Modifier.opensOnTouch(tr("عرض المصدر")) { selectedAnalysis = line }.padding(vertical = 6.dp)) {
                                Surface(color = MaterialTheme.colorScheme.tertiaryContainer,
                                    shape = RoundedCornerShape(6.dp)) {
                                    Text(tr("تحليل"), modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                        style = MaterialTheme.typography.labelSmall)
                                }
                                Text(line.text, style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                        line.type == "fact" && line.status == AnswerSourceFlow.Status.SUPPORTED ->
                            Text(line.text, color = MaterialTheme.colorScheme.onSurface,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.opensOnTouch(tr("عرض المصدر")) { selectedQuote = line }
                                    .padding(vertical = 6.dp))
                        else -> Column(Modifier.padding(vertical = 6.dp)) {
                            SelectionContainer {
                                Text(line.text.ifBlank { "[source]" },
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
                if (SourceNote.unverified(sourceLines) > 0) Text("⚠ " + stringResource(R.string.label_not_verified),
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall, modifier = Modifier.announced())
            }
            message.progress?.let { workButtons(it) }
            message.outputs.forEach { OutputFileCard(it) }
            // Wraps on a narrow screen: the time was pushed off the edge (owner's phone, Dec 26 2026).
            FlowRow(verticalArrangement = Arrangement.Center) {
                answerVersionSwitch()
                IconButton(onClick = copy, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.ContentCopy, tr("نسخ"), Modifier.size(18.dp))
                }
                org.ecangi.agent.cleanv2.voice.readAloudButton(message.timestamp.toString(), VisualBlock.inWords(message.content))
                if (hasSources(shown, sourceLines)) TextButton(onClick = copyEvidence) { Text(tr("نسخ مع المصادر")) }
                IconButton(onClick = { shareText(context, visibleContent) }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.Share, tr("مشاركة"), Modifier.size(18.dp))
                }
                IconButton(onClick = { org.ecangi.agent.cleanv2.PrintAnswer.print(context, "Eagle", visibleContent) },
                    modifier = Modifier.size(48.dp)) { Icon(Icons.Default.Print, tr("طباعة"), Modifier.size(18.dp)) }
                if (onRegenerate != null) IconButton(onClick = onRegenerate, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.Refresh, tr("أجب من جديد"), Modifier.size(18.dp))
                }
                if (shouldShowTimestamp(showTimestamp)) Text(time, maxLines = 1, softWrap = false,
                    style = MaterialTheme.typography.labelSmall.copy(textDirection = TextDirection.Ltr),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        }
    }
    selectedQuote?.let { source ->
        AlertDialog(onDismissRequest = { selectedQuote = null },
            title = { Text(tr("اقتباس من المصدر")) },
            text = { Text(tr("المصدر: %s\n%s\n%s", source.sourceId, source.quote, source.sourceId?.let { urls[it] } ?: "")) },
            confirmButton = { TextButton(onClick = { selectedQuote = null }) { Text(tr("إغلاق")) } })
    }
    selectedAnalysis?.let { analysis ->
        AlertDialog(onDismissRequest = { selectedAnalysis = null },
            title = { Text(tr("أساس التحليل")) },
            text = { Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                analysis.basis.forEach { index ->
                    val item = sourceLines?.getOrNull(index)
                    if (item != null) {
                        Text("#${index + 1} · ${if (item.type == "calc") tr("حساب") else tr("حقيقة")}",
                            style = MaterialTheme.typography.titleSmall)
                        if (item.type == "calc") Text("${item.expression} = ${item.result}")
                        else {
                            Text(item.quote.orEmpty())
                            Text(item.sourceId?.let { urls[it] } ?: item.sourceId.orEmpty(),
                                style = MaterialTheme.typography.bodySmall)
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            } },
            confirmButton = { TextButton(onClick = { selectedAnalysis = null }) { Text(tr("إغلاق")) } })
    }
}
