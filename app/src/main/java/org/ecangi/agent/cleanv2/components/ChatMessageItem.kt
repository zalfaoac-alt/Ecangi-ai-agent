package org.ecangi.agent.cleanv2.components

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.SourceLedger
import org.ecangi.agent.R
import androidx.compose.ui.res.stringResource
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.ecangi.agent.iaaa.cite.CitedExport

data class ChatMessage(val role: String, val content: String, val timestamp: Long = System.currentTimeMillis())

internal fun isUserMessage(message: ChatMessage): Boolean = message.role == "user"
internal fun shouldShowTimestamp(allowed: Boolean) = allowed
internal fun visibleEvidence(lines: List<AnswerSourceFlow.Line>) = lines
    .filter { it.type != "calc" }.joinToString("\n") { it.text }

/** Export includes only ledger URLs, never model-invented links or fetched page bodies. */
internal fun buildEvidenceExport(
    lines: List<AnswerSourceFlow.Line>?, fallback: String,
    urls: Map<String, String>
): String {
    if (lines == null) return "النوع: غير موثّق\nالنص: $fallback\nالسبب: no_structured_evidence"
    return lines.mapIndexed { index, line ->
        buildString {
            append("#${index + 1}\nالنوع: ${line.type}\n")
            append("النص: ${line.text}\n")
            append("الحالة: ${if (line.status == AnswerSourceFlow.Status.SUPPORTED) "مدعوم" else "غير موثّق"}\n")
            append("الاقتباس: ${line.quote ?: "غير متوفر"}\n")
            append("المصدر: ${line.sourceId ?: "غير متوفر"}\n")
            append("الرابط: ${line.sourceId?.let { urls[it] } ?: "غير متوفر"}\n")
            if (line.type == "calc") append("العملية: ${line.expression}\nالنتيجة: ${line.result}\n")
            if (line.type == "analysis") append("basis (0-based): ${line.basis.joinToString(", ")}\n")
            append("سبب الرفض: ${line.reason ?: "لا يوجد"}")
        }
    }.joinToString("\n\n")
}

@Composable
fun ChatMessageItem(message: ChatMessage, onSpeak: (String) -> Unit,
                    sourceLines: List<AnswerSourceFlow.Line>? = null,
                    cited: CitedAnswerVerifier.Result? = null,
                    showTimestamp: Boolean = true) {
    val isUser = isUserMessage(message)
    val visibleContent = if (isUser) message.content else
        sourceLines?.let(::visibleEvidence) ?: AnswerSourceFlow.stripMarkdown(message.content)
    var selectedQuote by remember(message) { mutableStateOf<AnswerSourceFlow.Line?>(null) }
    var selectedAnalysis by remember(message) { mutableStateOf<AnswerSourceFlow.Line?>(null) }
    var selectedCitation by remember(message) { mutableStateOf<CitedAnswerVerifier.Citation?>(null) }
    val time = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date(message.timestamp))
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val urls = remember(context, sourceLines, cited) {
        if (sourceLines == null && cited == null) emptyMap() else runCatching {
            SourceLedger(context.applicationContext.filesDir).list().associate { it.sourceId to it.url }
        }.getOrDefault(emptyMap())
    }
    val copy: () -> Unit = {
        clipboard.setText(AnnotatedString(visibleContent))
        Toast.makeText(context, "تم النسخ", Toast.LENGTH_SHORT).show()
    }
    val copyEvidence: () -> Unit = {
        clipboard.setText(AnnotatedString(if (cited != null) CitedExport.build(cited, urls)
            else buildEvidenceExport(sourceLines, visibleContent, urls)))
        Toast.makeText(context, "تم النسخ مع المصادر", Toast.LENGTH_SHORT).show()
    }

    if (isUser) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            Box(Modifier.widthIn(max = 300.dp)
                .clip(RoundedCornerShape(20.dp, 20.dp, 4.dp, 20.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant).padding(16.dp)) {
                SelectionContainer {
                    Text(message.content, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyLarge)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (shouldShowTimestamp(showTimestamp)) Text(time,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                IconButton(onClick = copy, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.ContentCopy, "Copy", Modifier.size(16.dp))
                }
            }
        }
    } else {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.Start) {
            if (cited != null && cited.mode == CitedAnswerVerifier.Mode.CHAT) Column {
                // A general answer is one natural text block, never split sentence by sentence.
                SelectionContainer {
                    Text(cited.plainText, color = MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(vertical = 8.dp))
                }
                Text(stringResource(R.string.label_general_answer),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall)
            } else if (cited != null) Column {
                cited.segments.forEach { seg ->
                    Column(Modifier.padding(vertical = 4.dp)) {
                        SelectionContainer {
                            Text(CitedAnswerVerifier.stripMarkers(seg.text),
                                color = MaterialTheme.colorScheme.onSurface,
                                style = MaterialTheme.typography.bodyLarge)
                        }
                        if (seg.markers.isNotEmpty() || seg.status == CitedAnswerVerifier.Status.UNVERIFIED)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                seg.markers.forEach { n ->
                                    val c = cited.validCitations[n]
                                    TextButton(onClick = { if (c != null) selectedCitation = c },
                                        enabled = c != null,
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                                        modifier = Modifier.height(28.dp)) { Text("[$n]", style = MaterialTheme.typography.labelMedium) }
                                }
                                if (seg.status == CitedAnswerVerifier.Status.UNVERIFIED)
                                    Text(stringResource(R.string.label_not_verified),
                                        color = MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.labelSmall)
                            }
                    }
                }
                if (cited.mode == CitedAnswerVerifier.Mode.CHAT)
                    Text(stringResource(R.string.label_general_answer),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall)
                else {
                    Text(stringResource(R.string.source_coverage, cited.supportedCount, cited.segments.size),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall)
                    if (cited.validCitations.isNotEmpty()) {
                        Text(stringResource(R.string.sources_title), style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(top = 8.dp))
                        cited.validCitations.toSortedMap().forEach { (n, c) ->
                            Text("[$n] " + (c.sourceId?.let { urls[it] } ?: c.sourceId.orEmpty()),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable { selectedCitation = c }.padding(vertical = 2.dp))
                        }
                    }
                }
            } else if (sourceLines == null) SelectionContainer {
                Text(visibleContent, color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(vertical = 8.dp))
            } else Column {
                sourceLines.filter { it.type != "calc" }.forEach { line ->
                    when {
                        line.type == "analysis" && line.status == AnswerSourceFlow.Status.SUPPORTED -> {
                            Column(Modifier.clickable { selectedAnalysis = line }.padding(vertical = 6.dp)) {
                                Surface(color = MaterialTheme.colorScheme.tertiaryContainer,
                                    shape = RoundedCornerShape(6.dp)) {
                                    Text("تحليل", modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                        style = MaterialTheme.typography.labelSmall)
                                }
                                Text(line.text, style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                        line.type == "fact" && line.status == AnswerSourceFlow.Status.SUPPORTED ->
                            Text(line.text, color = MaterialTheme.colorScheme.onSurface,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.clickable { selectedQuote = line }
                                    .padding(vertical = 6.dp))
                        else -> Column(Modifier.padding(vertical = 6.dp)) {
                            SelectionContainer {
                                Text(line.text.ifBlank { "[source]" },
                                    color = MaterialTheme.colorScheme.onSurface,
                                    style = MaterialTheme.typography.bodyLarge)
                            }
                            Text("غير موثّق", color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = copy, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.ContentCopy, "Copy", Modifier.size(16.dp))
                }
                TextButton(onClick = copyEvidence) { Text("نسخ مع المصادر") }
                IconButton(onClick = { onSpeak(visibleContent) }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.VolumeUp, "Listen", Modifier.size(18.dp))
                }
                if (shouldShowTimestamp(showTimestamp)) Text(time,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    selectedQuote?.let { source ->
        AlertDialog(onDismissRequest = { selectedQuote = null },
            title = { Text("اقتباس من المصدر") },
            text = { Text("المصدر: ${source.sourceId}\n${source.quote}\n${source.sourceId?.let { urls[it] } ?: ""}") },
            confirmButton = { TextButton(onClick = { selectedQuote = null }) { Text("إغلاق") } })
    }
    selectedAnalysis?.let { analysis ->
        AlertDialog(onDismissRequest = { selectedAnalysis = null },
            title = { Text("أساس التحليل") },
            text = { Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                analysis.basis.forEach { index ->
                    val item = sourceLines?.getOrNull(index)
                    if (item != null) {
                        Text("#${index + 1} · ${if (item.type == "calc") "حساب" else "حقيقة"}",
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
            confirmButton = { TextButton(onClick = { selectedAnalysis = null }) { Text("إغلاق") } })
    }
    selectedCitation?.let { c ->
        AlertDialog(onDismissRequest = { selectedCitation = null },
            title = { Text(stringResource(R.string.quote_dialog_title)) },
            text = { Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                Text(c.quote.orEmpty())
                Spacer(Modifier.height(8.dp))
                Text(c.sourceId?.let { urls[it] } ?: c.sourceId.orEmpty(), style = MaterialTheme.typography.bodySmall)
            } },
            confirmButton = { TextButton(onClick = { selectedCitation = null }) { Text(stringResource(R.string.action_close)) } })
    }
}
