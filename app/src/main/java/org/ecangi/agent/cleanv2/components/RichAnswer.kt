package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.Formats
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.cite.AnswerAnnotator
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.ecangi.agent.iaaa.cite.MarkdownLite
import org.ecangi.agent.iaaa.cite.NumberDirection
import org.ecangi.agent.iaaa.cite.SourceGroups

// pure:start
/** One styled range of a laid-out line. Kept free of Compose types so it is unit-tested on the JVM. */
internal enum class RunKind { BOLD, ITALIC, CODE, CITE, UNVERIFIED, DERIVED, STRIKE, UNDERLINE, LINK, MATH }
internal data class InlineRun(val start: Int, val end: Int, val kind: RunKind, val n: Int = 0, val url: String = "")
internal data class LaidText(val text: String, val runs: List<InlineRun>)

/** Flattens MarkdownLite inlines into display text plus style runs; flags become visible labels. */
internal fun layoutInlines(
    inlines: List<MarkdownLite.Inline>,
    unverifiedLabel: String,
    derivedLabel: String,
    glyphOnly: Boolean = false,
    numbers: (String) -> String = { it }
): LaidText {
    val sb = StringBuilder()
    val runs = mutableListOf<InlineRun>()
    fun walk(nodes: List<MarkdownLite.Inline>) {
        nodes.forEach { node ->
            val start = sb.length
            when (node) {
                is MarkdownLite.Text -> sb.append(numbers(node.text))
                is MarkdownLite.Bold -> { walk(node.children); runs += InlineRun(start, sb.length, RunKind.BOLD) }
                is MarkdownLite.Italic -> { walk(node.children); runs += InlineRun(start, sb.length, RunKind.ITALIC) }
                is MarkdownLite.Code -> { sb.append(node.text); runs += InlineRun(start, sb.length, RunKind.CODE) }
                is MarkdownLite.Cite -> { sb.append("[${node.n}]"); runs += InlineRun(start, sb.length, RunKind.CITE, node.n) }
                is MarkdownLite.Strike, is MarkdownLite.Underline, is MarkdownLite.Link,
                is MarkdownLite.Math, is MarkdownLite.Check -> RichExtras.extra(node, sb, runs) { walk(it) }
                is MarkdownLite.Flag -> {
                    if (sb.isNotEmpty() && !sb.last().isWhitespace()) sb.append(' ')
                    val s = sb.length
                    sb.append(FlagNote.text(node.derived, unverifiedLabel, derivedLabel, glyphOnly))
                    runs += InlineRun(s, sb.length, if (node.derived) RunKind.DERIVED else RunKind.UNVERIFIED)
                }
            }
        }
    }
    walk(inlines)
    return LaidText(sb.toString(), runs)
}

/** Column widths in dp so every row of a table lines up; long cells wrap inside their width. */
internal fun tableColumnWidthsDp(table: MarkdownLite.Table): List<Int> =
    table.header.indices.map { col ->
        val longest = (listOf(table.header) + table.rows).maxOf { row ->
            val cell = row.getOrNull(col) ?: emptyList()
            // A status label ("Not verified") is drawn in the cell, so it needs room too.
            MarkdownLite.plain(cell).length + cell.count { it is MarkdownLite.Flag } * FLAG_LABEL_CHARS
        }
        (longest * 8 + 24).coerceIn(64, 240)
    }

internal const val FLAG_LABEL_CHARS = 16

internal fun sourceLineText(group: SourceGroups.Group): String =
    group.numbers.joinToString("") { "[$it]" } + " " + SourceGroups.display(group.url)
private val NOT_SPEECH = Regex("(?is)```.*?(?:```|\\z)|(?:https?://|www\\.)\\S+|\\S+@\\S+")
private const val NAMES_ALLOWED = 2

/**
 * Which way a text reads, by its words: most of them, or the first when foreign names fill an Arabic sentence.
 * Code, web and mail addresses say nothing about the language of the sentence around them.
 */
internal fun isRightToLeft(text: String): Boolean {
    fun arabic(c: Char) = c in '\u0590'..'\u08FF' || c in '\uFB1D'..'\uFDFF' || c in '\uFE70'..'\uFEFF'
    val words = NOT_SPEECH.replace(text, " ").split(' ', '\n', '\t').mapNotNull { word -> word.firstOrNull { it.isLetter() } }
    val rtl = words.count(::arabic)
    val other = words.size - rtl
    return rtl > other || (words.firstOrNull()?.let(::arabic) == true && rtl * NAMES_ALLOWED >= other)
}
// pure:end

/** Each block follows its own language; a block without letters (numbers only) follows the answer. */
private fun directionOf(text: String, answerRtl: Boolean): TextDirection = when {
    text.none { it.isLetter() } -> if (answerRtl) TextDirection.Rtl else TextDirection.Ltr
    isRightToLeft(text) -> TextDirection.Rtl
    else -> TextDirection.Ltr
}

private data class InlineColors(val cite: Color, val error: Color, val muted: Color, val codeBg: Color)

private fun annotated(laid: LaidText, colors: InlineColors, clickable: Set<Int>, onCite: (Int) -> Unit): AnnotatedString =
    buildAnnotatedString {
        append(laid.text)
        RichExtras.autolink(this, laid, colors.cite)
        laid.runs.forEach { r ->
            when (r.kind) {
                RunKind.BOLD -> addStyle(SpanStyle(fontWeight = FontWeight.Bold), r.start, r.end)
                RunKind.ITALIC -> addStyle(SpanStyle(fontStyle = FontStyle.Italic), r.start, r.end)
                RunKind.CODE -> addStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = colors.codeBg), r.start, r.end)
                RunKind.CITE -> {
                    val active = r.n in clickable
                    addStyle(SpanStyle(color = if (active) colors.cite else colors.muted, fontSize = 0.85.em,
                        fontWeight = FontWeight.Medium), r.start, r.end)
                    if (active) addLink(LinkAnnotation.Clickable(tag = "cite:${r.n}", styles = null,
                        linkInteractionListener = LinkInteractionListener { onCite(r.n) }), r.start, r.end)
                }
                RunKind.STRIKE, RunKind.UNDERLINE, RunKind.MATH, RunKind.LINK -> RichExtras.style(this, r, colors.cite)
                RunKind.UNVERIFIED -> addStyle(SpanStyle(color = colors.error, fontSize = 0.8.em), r.start, r.end)
                RunKind.DERIVED -> addStyle(SpanStyle(color = colors.muted, fontSize = 0.8.em), r.start, r.end)
            }
        }
    }

/** Draws the Markdown subset: headings, paragraphs, lists, tables, code, rules, inline [n] and flags. */
@Composable
internal fun RichMarkdown(markdown: String, clickable: Set<Int> = emptySet(), onCite: (Int) -> Unit = {}) {
    val scheme = MaterialTheme.colorScheme
    val colors = InlineColors(scheme.primary, scheme.error, scheme.onSurfaceVariant, scheme.surfaceVariant)
    val unverified = stringResource(R.string.label_not_verified)
    val derived = stringResource(R.string.label_derived)
    val style = FormatChoice.style
    val blocks = remember(markdown, style) { MarkdownLite.parse(Formats.show(markdown, style)) }
    val text: (List<MarkdownLite.Inline>) -> AnnotatedString = {
        annotated(layoutInlines(it, unverified, derived, glyphOnly = true, NumberDirection::keep), colors, clickable, onCite) }
    val body = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface)
    // Arabic answers read right to left: alignment, list bullets and table columns follow.
    val rtl = remember(markdown) { isRightToLeft(markdown) }
    val dir: (AnnotatedString) -> TextDirection = { directionOf(it.text, rtl) }
    CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
    carefulLinks { plainCopy { SelectionContainer {
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            blocks.forEach { block ->
                when (block) {
                    is MarkdownLite.Heading -> text(block.inlines).let { t -> Text(t, Modifier.semantics { heading() }, style = headingStyle(block.level)
                        .copy(fontWeight = FontWeight.Bold, color = scheme.onSurface, textDirection = dir(t))) }
                    is MarkdownLite.Paragraph -> text(block.inlines).let { t -> Text(t, style = body.copy(textDirection = dir(t))) }
                    is MarkdownLite.BulletList, is MarkdownLite.OrderedList ->
                        RichExtras.listRows(block, text, body, dir)
                    is MarkdownLite.Quote -> RichExtras.quote(text(block.inlines), body, scheme.primary, dir)
                    is MarkdownLite.Table -> TableView(block, text, rtl)
                    is MarkdownLite.CodeBlock -> fencedBlockView(block.text, block.lang)
                    MarkdownLite.Rule -> HorizontalDivider(Modifier.testTag("eagle-answer-rule"))
                }
            }
            val noteStyle = MaterialTheme.typography.labelSmall.copy(textDirection = TextDirection.Content)
            FlagNote.lines(markdown, unverified, derived).forEach { Text(it, color = scheme.onSurfaceVariant, style = noteStyle) }
        }
    } } }
    }
}

/** TXT-02: each level is smaller than the one above it, and the last ones keep the size of the text. */
@Composable
private fun headingStyle(level: Int) = MaterialTheme.typography.run {
    listOf(headlineSmall, titleLarge, titleMedium, titleSmall)[(level - 1).coerceIn(0, 3)]
}

@Composable
private fun TableView(table: MarkdownLite.Table, text: (List<MarkdownLite.Inline>) -> AnnotatedString, rtl: Boolean) {
    val widths = remember(table) { tableColumnWidthsDp(table) }
    val line = MaterialTheme.colorScheme.outlineVariant
    val style = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface)
    // Screen width, not BoxWithConstraints: no subcomposition inside the chat list.
    if (widths.sum() > LocalConfiguration.current.screenWidthDp - 32) Text(stringResource(R.string.table_scroll_hint),
        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Column(Modifier.horizontalScroll(rememberScrollState()).border(1.dp, line, RoundedCornerShape(4.dp))) {
        (listOf(table.header) + table.rows).forEachIndexed { r, row ->
            Row(Modifier.height(IntrinsicSize.Min)
                .background(if (r == 0) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)) {
                widths.forEachIndexed { c, w ->
                    Box(Modifier.width(w.dp).fillMaxHeight().border(0.5.dp, line).padding(horizontal = 8.dp, vertical = 6.dp)) {
                        val cell = text(row.getOrNull(c) ?: emptyList())
                        val cellStyle = style.copy(textDirection = directionOf(cell.text, rtl))
                        Text(cell, style = if (r == 0) cellStyle.copy(fontWeight = FontWeight.Bold) else cellStyle)
                    }
                }
            }
        }
    }
}

/** SRC-05 and SRC-11: what the owner should know about where the answer comes from; nothing when there is nothing to say. */
internal fun sourceNotes(support: SourceGroups.Support, usedPrivate: Boolean): List<String> = listOfNotNull(
    when (support) {
        SourceGroups.Support.ONE_SITE -> tr("كل المصادر من موقع واحد")
        SourceGroups.Support.SAME_TEXT -> tr("المواقع تنقل النص نفسه، فهي مصدر واحد")
        else -> null
    },
    if (usedPrivate) tr("فيه أيضاً معلومات خاصة بك، من ذاكرتك أو هاتفك أو تطبيقاتك، لا من مصادر منشورة") else null
)

/** A verified envelope answer: rich text, inline [n] and flags, coverage line, grouped sources and quotes. */
@Composable
internal fun CitedAnswerView(cited: CitedAnswerVerifier.Result, urls: Map<String, String>) {
    val research = cited.mode == CitedAnswerVerifier.Mode.RESEARCH
    val groups = remember(cited, urls) { SourceGroups.fromResult(cited, urls) }
    var open by remember(cited, urls) { mutableStateOf<List<SourceGroups.Group>>(emptyList()) }
    val markdown = remember(cited) {
        if (research && cited.answer.isNotBlank()) AnswerAnnotator.annotate(cited) else cited.plainText
    }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column {
        RichMarkdown(markdown, cited.validCitations.keys) { n -> open = SourceGroups.groupsForMarker(groups, n) }
        val label = MaterialTheme.typography.labelSmall.copy(textDirection = TextDirection.Content)
        if (!research) {
            val language = cited.memorySourceLanguage
            val context = androidx.compose.ui.platform.LocalContext.current
            val memoryLabel = remember(context, language) {
                language?.let {
                    val config = android.content.res.Configuration(context.resources.configuration)
                    config.setLocale(java.util.Locale.forLanguageTag(it))
                    context.createConfigurationContext(config).getString(R.string.label_memory_answer)
                }
            }
            // A plain chat answer carries no note of its own: the line under the message box already says to check.
            memoryLabel?.let { Text(it, color = muted, style = label) }
        }
        else {
            if (cited.factualCount > 0) Text(stringResource(R.string.source_coverage, cited.supportedCount, cited.factualCount),
                color = muted, style = label)
            sourceNotes(SourceGroups.support(cited, urls), cited.usedPrivate).forEach { Text(it, color = muted, style = label) }
            if (groups.isNotEmpty()) {
                Text(stringResource(R.string.sources_title), style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 8.dp).asHeading())
                groups.forEach { g ->
                    Text(sourceLineText(g), style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.opensOnTouch(tr("عرض المصدر")) { open = listOf(g) })
                }
            }
        }
    }
    if (open.isNotEmpty()) {
        AlertDialog(onDismissRequest = { open = emptyList() },
            title = { Text(stringResource(R.string.quote_dialog_title)) },
            text = { Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                open.forEach { g ->
                    SourceGroups.quotesForGroup(cited, g, urls).forEach { (n, citation) ->
                        Text("[$n] " + citation.quote.orEmpty())
                        Spacer(Modifier.height(8.dp))
                    }
                    Text(g.url, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                }
            } },
            confirmButton = { TextButton(onClick = { open = emptyList() }) { Text(stringResource(R.string.action_close)) } })
    }
}
