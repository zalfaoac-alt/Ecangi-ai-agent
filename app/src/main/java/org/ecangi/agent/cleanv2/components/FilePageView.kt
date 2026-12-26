package org.ecangi.agent.cleanv2.components

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.FilePage
import org.ecangi.agent.cleanv2.FilePages
import org.ecangi.agent.cleanv2.WordBlock
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.cite.NumberDirection
import org.ecangi.agent.iaaa.deepmemory.TextIndex

/** Pure parts of showing a page: where the searched words stand, and how wide the columns of a sheet are. */
internal object PageLook {
    private const val NARROWEST = 56
    private const val WIDEST = 260
    private const val LETTER = 9
    private const val EDGES = 20
    private const val MEASURED = 200
    private val WORD = Regex("\\S+")

    /** The places of [query] in [text], word by word, whatever the Arabic marks and forms of the letters. */
    fun marks(text: String, query: String): List<IntRange> {
        val wanted = TextIndex.normalize(query.trim()).split(' ').filter { it.isNotEmpty() }
        if (wanted.isEmpty()) return emptyList()
        val words = WORD.findAll(text).toList()
        return words.indices.filter { at ->
            wanted.indices.all { step -> words.getOrNull(at + step)?.let { wanted[step] in TextIndex.normalize(it.value) } == true }
        }.map { at -> words[at].range.first..words[at + wanted.size - 1].range.last }
    }

    /** The first row that holds the searched words, or -1. A long sheet goes there by itself. */
    fun firstRow(rows: List<List<String>>, query: String): Int {
        val wanted = TextIndex.normalize(query.trim())
        return if (wanted.isEmpty()) -1 else rows.indexOfFirst { row -> wanted in TextIndex.normalize(row.joinToString(" | ")) }
    }

    fun columnWidths(rows: List<List<String>>): List<Int> {
        val sample = rows.take(MEASURED)
        return (0 until (rows.maxOfOrNull { it.size } ?: 0)).map { column ->
            val longest = sample.maxOfOrNull { row -> row.getOrNull(column).orEmpty().lines().maxOf { it.length } } ?: 0
            (longest * LETTER + EDGES).coerceIn(NARROWEST, WIDEST)
        }
    }
}

/** One page: a real page or picture with zoom, a sheet as a table, a document with its headings, or words. */
@Composable
internal fun filePageView(pages: FilePages, number: Int, found: String) {
    when (val page = pages.page(number)) {
        is FilePage.Drawn -> drawnPage(pages, number, page.text)
        is FilePage.Grid -> gridPage(page, found)
        is FilePage.Document -> documentPage(page.blocks, found)
        is FilePage.Markdown -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)) { RichMarkdown(page.text) }
        is FilePage.Words -> SelectionContainer {
            pageText(page.text, found, MaterialTheme.typography.bodyMedium,
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp))
        }
    }
}

@Composable
private fun drawnPage(pages: FilePages, number: Int, words: String) {
    var picture by remember(pages, number) { mutableStateOf<Bitmap?>(null) }
    var broken by remember(pages, number) { mutableStateOf(false) }
    LaunchedEffect(pages, number) {
        picture = withContext(Dispatchers.IO) { runCatching { pages.picture(number) }.getOrNull() }
        broken = picture == null
    }
    if (broken) Text(tr("تعذّر عرض هذه الصفحة"), Modifier.padding(24.dp).testTag("eagle-page-problem").announced())
    else if (picture == null) opening(tr("تُفتح الصفحة…"))
    else zoomablePicture(picture, label = tr("صفحة %s من %s", number + 1, pages.count) + ". " + words)
}

@Composable
private fun pageText(text: String, found: String, style: TextStyle, modifier: Modifier = Modifier) {
    val mark = MaterialTheme.colorScheme.tertiaryContainer
    val shown: AnnotatedString = remember(text, found, mark) {
        val kept = NumberDirection.keep(text)
        buildAnnotatedString {
            append(kept)
            PageLook.marks(kept, found).forEach { addStyle(SpanStyle(background = mark), it.first, it.last + 1) }
        }
    }
    Text(shown, modifier, style = style.copy(textDirection = TextDirection.Content))
}

@Composable
private fun documentPage(blocks: List<WordBlock>, found: String) {
    SelectionContainer {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(blocks) { _, block ->
                val type = MaterialTheme.typography
                when (block) {
                    is WordBlock.Heading -> pageText(block.text, found, (if (block.level == 1) type.titleLarge else type.titleMedium)
                        .copy(fontWeight = FontWeight.Bold), Modifier.fillMaxWidth().semantics { heading() })
                    is WordBlock.Item -> pageText("• " + block.text, found, type.bodyMedium, Modifier.fillMaxWidth())
                    is WordBlock.Paragraph -> pageText(block.text, found, type.bodyMedium, Modifier.fillMaxWidth())
                    is WordBlock.Table -> sheetDirection(block.rows) {
                        val widths = remember(block) { PageLook.columnWidths(block.rows) }
                        Column(Modifier.horizontalScroll(rememberScrollState())) {
                            block.rows.forEachIndexed { at, row -> gridRow(row, widths, at == 0, found) }
                        }
                    }
                }
            }
        }
    }
}

/** An Arabic table starts at the right, as Excel and Word show it. */
@Composable
private fun sheetDirection(rows: List<List<String>>, content: @Composable () -> Unit) {
    val arabic = remember(rows) { isRightToLeft(rows.take(3).joinToString(" ") { it.joinToString(" ") }) }
    CompositionLocalProvider(LocalLayoutDirection provides (if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr),
        content = content)
}

@Composable
private fun gridPage(page: FilePage.Grid, found: String) {
    val widths = remember(page) { PageLook.columnWidths(page.rows) }
    val list = rememberLazyListState()
    LaunchedEffect(page, found) {
        val row = withContext(Dispatchers.Default) { PageLook.firstRow(page.rows, found) }
        if (row >= 0) list.scrollToItem(row)
    }
    Column(Modifier.fillMaxSize()) {
        if (page.name.isNotBlank()) Text(tr("الورقة: %s", page.name), Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            style = MaterialTheme.typography.titleSmall)
        sheetDirection(page.rows) {
            Box(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                LazyColumn(Modifier.width(widths.sum().coerceAtLeast(1).dp).testTag("eagle-sheet"), state = list) {
                    itemsIndexed(page.rows) { at, row -> gridRow(row, widths, at == 0, found) }
                }
            }
        }
    }
}

@Composable
private fun gridRow(row: List<String>, widths: List<Int>, first: Boolean, found: String) {
    val line = MaterialTheme.colorScheme.outlineVariant
    val style = MaterialTheme.typography.bodySmall.copy(fontWeight = if (first) FontWeight.Bold else FontWeight.Normal)
    Row(Modifier.height(IntrinsicSize.Min)
        .background(if (first) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)) {
        widths.forEachIndexed { column, width ->
            Box(Modifier.width(width.dp).fillMaxHeight().border(0.5.dp, line).padding(horizontal = 8.dp, vertical = 6.dp),
                contentAlignment = Alignment.CenterStart) { pageText(row.getOrNull(column).orEmpty(), found, style) }
        }
    }
}
