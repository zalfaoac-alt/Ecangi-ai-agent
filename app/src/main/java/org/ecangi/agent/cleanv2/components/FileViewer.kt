package org.ecangi.agent.cleanv2.components

import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Print
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File
import kotlin.math.roundToInt
import org.ecangi.agent.cleanv2.FileOrigin
import org.ecangi.agent.cleanv2.FilePages
import org.ecangi.agent.cleanv2.PrintFile
import org.ecangi.agent.cleanv2.ViewedFile
import org.ecangi.agent.cleanv2.openForViewing
import org.ecangi.agent.cleanv2.tr

/**
 * A file inside Eagle: page by page, searchable, with zoom for real pages. [onOutside] opens it in another app; his own
 * attachments stay inside Eagle, so for them there is none.
 */
@Composable
internal fun fileViewer(file: File, onOutside: (() -> Unit)?, onClose: () -> Unit) {
    var opened by remember(file) { mutableStateOf(ViewedFile()) }
    LaunchedEffect(file) { opened = openForViewing(file) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().testTag("eagle-file-viewer"), color = MaterialTheme.colorScheme.background) {
            Column {
                viewerTitle(file, opened.pages, onOutside, onClose)
                val pages = opened.pages
                val problem = opened.problem
                when {
                    problem != null -> Text(problem.words(), Modifier.padding(24.dp).testTag("eagle-file-problem"))
                    pages == null -> Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator()
                        Text(tr("يُفتح الملف…"), Modifier.padding(start = 12.dp))
                    }
                    else -> openedFile(pages, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun openedFile(pages: FilePages, modifier: Modifier) {
    var page by remember(pages) { mutableIntStateOf(0) }
    var words by remember(pages) { mutableStateOf("") }
    val places = remember(pages, words) { pages.find(words) }
    LaunchedEffect(places) { places.firstOrNull()?.let { page = it } }
    if ((0 until pages.count).any { pages.text(it).isNotBlank() }) viewerSearch(words, places, page, { words = it }) { page = it }
    Box(modifier.fillMaxWidth()) { filePageView(pages, page, words) }
    if (pages.count > 1) pageSteps(page, pages.count) { page = it }
}

@Composable
private fun viewerTitle(file: File, pages: FilePages?, onOutside: (() -> Unit)?, onClose: () -> Unit) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(file.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            Text(FileOrigin.words(file, context.filesDir), maxLines = 1, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (pages != null) IconButton(onClick = {
            runCatching { PrintFile.print(context, file, pages) }
                .onFailure { Toast.makeText(context, tr("تعذّرت الطباعة"), Toast.LENGTH_SHORT).show() }
        }) { Icon(Icons.Default.Print, tr("طباعة")) }
        if (onOutside != null) IconButton(onClick = onOutside) {
            Icon(Icons.AutoMirrored.Filled.OpenInNew, tr("افتح بتطبيق آخر"))
        }
        IconButton(onClick = onClose) { Icon(Icons.Default.Close, tr("إغلاق")) }
    }
}

@Composable
private fun viewerSearch(
    words: String, places: List<Int>, page: Int, onWords: (String) -> Unit, onPage: (Int) -> Unit
) {
    fun step(by: Int) = onPage(places[ChatFind.step(places.indexOf(page), by, places.size)])
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(words, onWords, Modifier.weight(1f), singleLine = true, label = { Text(tr("ابحث في الملف")) })
        if (words.isNotBlank()) Text(if (places.isEmpty()) tr("لا نتائج") else "${places.indexOf(page) + 1}/${places.size}",
            Modifier.padding(start = 8.dp))
        IconButton(enabled = places.size > 1, modifier = Modifier.why(WhyNot.first((places.size <= 1) to tr("لا موضع آخر."))), onClick = { step(-1) }) {
            Icon(Icons.Default.KeyboardArrowUp, tr("النتيجة السابقة"))
        }
        IconButton(enabled = places.size > 1, modifier = Modifier.why(WhyNot.first((places.size <= 1) to tr("لا موضع آخر."))), onClick = { step(1) }) {
            Icon(Icons.Default.KeyboardArrowDown, tr("النتيجة التالية"))
        }
    }
}

/** One page back or forward; in a long file a slider reaches any page at once. */
@Composable
private fun pageSteps(page: Int, count: Int, onPage: (Int) -> Unit) {
    if (count > MANY_PAGES) Slider(page.toFloat(), { onPage(it.roundToInt().coerceIn(0, count - 1)) },
        Modifier.padding(horizontal = 16.dp).testTag("eagle-page-slider").named(tr("صفحة %s من %s", page + 1, count)), valueRange = 0f..(count - 1).toFloat())
    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onPage(page - 1) }, enabled = page > 0, modifier = Modifier.why(WhyNot.first((page <= 0) to tr("هذه أول صفحة.")))) {
            Icon(Icons.Default.KeyboardArrowUp, tr("الصفحة السابقة")) }
        Text(tr("صفحة %s من %s", page + 1, count), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
        IconButton(onClick = { onPage(page + 1) }, enabled = page < count - 1, modifier = Modifier.why(WhyNot.first((page >= count - 1) to tr("هذه آخر صفحة.")))) {
            Icon(Icons.Default.KeyboardArrowDown, tr("الصفحة التالية")) }
    }
}

private const val MANY_PAGES = 10
