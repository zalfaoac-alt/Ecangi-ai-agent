package org.ecangi.agent.cleanv2

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Readable, bounded Markdown subset with deterministic Android-native components. */
internal data class RichBlock(
    val kind: String,
    val content: String = "",
    val cells: List<List<String>> = emptyList()
)

internal object RichMarkdownParser {
    private val heading = Regex("^#{1,4}\\s+(.+)$")
    private val list = Regex("^\\s*(?:[-*+]\\s+|\\d+[.)]\\s+)(.+)$")
    private val separator = Regex("^\\|?\\s*:?[-]{3,}:?\\s*(?:\\|\\s*:?[-]{3,}:?\\s*)+\\|?$")

    fun parse(text: String): List<RichBlock> {
        val lines = text.take(50_000).lines()
        val blocks = mutableListOf<RichBlock>()
        var index = 0
        while (index < lines.size && blocks.size < 300) {
            val line = lines[index].trimEnd()
            if (line.isBlank()) { index++; continue }
            if (line.trimStart().startsWith("```")) {
                val code = StringBuilder()
                index++
                while (index < lines.size && !lines[index].trimStart().startsWith("```")) {
                    if (code.isNotEmpty()) code.append('\n')
                    code.append(lines[index]); index++
                }
                if (index < lines.size) index++
                blocks += RichBlock("code", code.toString().take(12000))
                continue
            }
            if (line.trim() == "---") { blocks += RichBlock("divider"); index++; continue }
            val h = heading.matchEntire(line.trim())
            if (h != null) {
                blocks += RichBlock(if (line.trim().startsWith("# ")) "title" else "heading", h.groupValues[1])
                index++; continue
            }
            val item = list.matchEntire(line)
            if (item != null) {
                blocks += RichBlock("bullet", "• " + item.groupValues[1])
                index++; continue
            }
            if (line.startsWith(">")) {
                blocks += RichBlock("quote", line.trimStart('>', ' ')); index++; continue
            }
            if (line.trimStart().startsWith("|") && line.count { it == '|' } >= 2) {
                val rows = mutableListOf<List<String>>()
                while (index < lines.size && lines[index].trimStart().startsWith("|") &&
                    rows.size < 32) {
                    val raw = lines[index].trim()
                    if (!separator.matches(raw)) rows += raw.trim('|').split('|')
                        .map { it.trim().take(350) }.take(9)
                    index++
                }
                if (rows.isNotEmpty()) blocks += RichBlock("table", cells = rows)
                continue
            }
            val paragraph = StringBuilder(line)
            index++
            while (index < lines.size && lines[index].isNotBlank() &&
                !lines[index].trimStart().startsWith("#") &&
                !lines[index].trimStart().startsWith("|") &&
                !lines[index].trimStart().startsWith("```") &&
                !lines[index].trimStart().startsWith(">") &&
                list.matchEntire(lines[index]) == null && paragraph.length < 4000) {
                paragraph.append(' ').append(lines[index].trim()); index++
            }
            blocks += RichBlock("paragraph", paragraph.toString().take(6000))
        }
        return blocks
    }
}

/** Inline text preserves links, bold spans and code while limiting external links to HTTPS. */
private fun inline(text: String, color: androidx.compose.ui.graphics.Color): AnnotatedString {
    val builder = AnnotatedString.Builder()
    val pattern = Regex("""\[([^\]]+)]\((https://[^)\s]+)\)|\*\*([^*]+)\*\*|`([^`]+)`|(https://[^\s)]+)""")
    var from = 0
    for (match in pattern.findAll(text)) {
        builder.append(text.substring(from, match.range.first))
        when {
            match.groupValues[2].isNotEmpty() || match.groupValues[5].isNotEmpty() -> {
                val url = match.groupValues[2].ifEmpty { match.groupValues[5] }
                val label = match.groupValues[1].ifEmpty { url }
                builder.pushStringAnnotation("URL", url)
                builder.pushStyle(SpanStyle(color = color, fontWeight = FontWeight.Medium))
                builder.append(label); builder.pop(); builder.pop()
            }
            match.groupValues[3].isNotEmpty() -> {
                builder.pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                builder.append(match.groupValues[3]); builder.pop()
            }
            else -> builder.append(match.groupValues[4])
        }
        from = match.range.last + 1
    }
    builder.append(text.substring(from))
    return builder.toAnnotatedString()
}

/** Each block determines its own paragraph direction; mixed Arabic and URLs remain legible. */
@Composable
internal fun RichChatMessage(content: String) {
    val blocks = remember(content) { RichMarkdownParser.parse(content) }
    val colors = MaterialTheme.colorScheme
    val openUri = LocalUriHandler.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEach { block ->
            if (block.kind == "divider") {
                androidx.compose.material3.HorizontalDivider()
            } else if (block.kind == "table") {
                Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    block.cells.forEachIndexed { rowIndex, row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            row.forEach { cell ->
                                Surface(color = if (rowIndex == 0) colors.primaryContainer
                                    else colors.surface, tonalElevation = 1.dp) {
                                    Text(cell, Modifier.widthIn(min = 96.dp, max = 155.dp)
                                        .padding(6.dp),
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = if (rowIndex == 0) FontWeight.Bold else FontWeight.Normal)
                                }
                            }
                        }
                    }
                }
            } else {
                val rtl = block.content.any { it in '\u0600'..'\u06FF' }
                val base = when (block.kind) {
                    "title" -> MaterialTheme.typography.titleMedium
                    "heading" -> MaterialTheme.typography.titleSmall
                    "code" -> MaterialTheme.typography.bodySmall
                    else -> MaterialTheme.typography.bodyMedium
                }
                val style = base.merge(TextStyle(
                    textDirection = if (rtl) TextDirection.Rtl else TextDirection.Ltr,
                    textAlign = if (rtl) TextAlign.Right else TextAlign.Left))
                if (block.kind == "code") {
                    Surface(color = colors.surface, tonalElevation = 1.dp) {
                        Text(block.content, Modifier.fillMaxWidth()
                            .horizontalScroll(rememberScrollState()).padding(7.dp),
                            style = style)
                    }
                } else {
                    val annotated = remember(block.content, colors.primary) {
                        inline(block.content, colors.primary)
                    }
                    ClickableText(
                        text = annotated,
                        modifier = Modifier.fillMaxWidth(),
                        style = style.copy(color = colors.onSurface),
                        onClick = { offset ->
                            annotated.getStringAnnotations("URL", offset, offset).firstOrNull()
                                ?.item?.takeIf { it.startsWith("https://") }
                                ?.let { url -> runCatching { openUri.openUri(url) } }
                        }
                    )
                }
            }
        }
    }
}
