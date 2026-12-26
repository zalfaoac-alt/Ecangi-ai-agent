package org.ecangi.agent.cleanv2.components

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.FilePages
import org.ecangi.agent.cleanv2.ViewedFile
import org.ecangi.agent.cleanv2.openForViewing
import org.ecangi.agent.cleanv2.tr

/**
 * A file inside Eagle: page by page, searchable, with zoom for real pages. [onOutside] opens it in another app; his own
 * attachments stay inside Eagle, so for them there is none. */
@Composable
internal fun fileViewer(file: File, onOutside: (() -> Unit)?, onClose: () -> Unit) {
    var opened by remember(file) { mutableStateOf(ViewedFile()) }
    LaunchedEffect(file) { opened = openForViewing(file) }
    var page by remember(file) { mutableIntStateOf(0) }
    var words by remember(file) { mutableStateOf("") }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().testTag("eagle-file-viewer"), color = MaterialTheme.colorScheme.background) {
            Column {
                viewerTitle(file.name, onOutside, onClose)
                val pages = opened.pages
                when {
                    opened.failed -> Text(tr("لا يمكن عرض هذا الملف هنا"), Modifier.padding(24.dp))
                    pages == null -> Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator()
                        Text(tr("يُفتح الملف…"), Modifier.padding(start = 12.dp))
                    }
                    else -> {
                        val places = remember(pages, words) { pages.find(words) }
                        LaunchedEffect(places) { places.firstOrNull()?.let { page = it } }
                        viewerSearch(words, places, page, { words = it }) { page = it }
                        Box(Modifier.weight(1f).fillMaxWidth()) { viewedPage(pages, page) }
                        pageSteps(page, pages.count) { page = it }
                    }
                }
            }
        }
    }
}

@Composable
private fun viewerTitle(name: String, onOutside: (() -> Unit)?, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleMedium)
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
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(words, onWords, Modifier.weight(1f), singleLine = true, label = { Text(tr("ابحث في الملف")) })
        if (words.isNotBlank()) Text("${places.indexOf(page) + 1}/${places.size}", Modifier.padding(start = 8.dp))
        IconButton(enabled = places.size > 1,
            onClick = { onPage(places[ChatFind.step(places.indexOf(page), 1, places.size)]) }) {
            Icon(Icons.Default.KeyboardArrowDown, tr("النتيجة التالية"))
        }
    }
}

@Composable
private fun viewedPage(pages: FilePages, page: Int) {
    if (pages.drawn) {
        var picture by remember(pages, page) { mutableStateOf<Bitmap?>(null) }
        LaunchedEffect(pages, page) {
            picture = withContext(Dispatchers.IO) { runCatching { pages.picture(page) }.getOrNull() }
        }
        zoomablePicture(picture, label = tr("صفحة %s من %s", page + 1, pages.count) + ". " + pages.text(page))
    } else SelectionContainer {
        Text(pages.text(page), Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content))
    }
}

@Composable
private fun pageSteps(page: Int, count: Int, onPage: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onPage(page - 1) }, enabled = page > 0) {
            Icon(Icons.Default.KeyboardArrowUp, tr("الصفحة السابقة")) }
        Text(tr("صفحة %s من %s", page + 1, count), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
        IconButton(onClick = { onPage(page + 1) }, enabled = page < count - 1) {
            Icon(Icons.Default.KeyboardArrowDown, tr("الصفحة التالية")) }
    }
}
