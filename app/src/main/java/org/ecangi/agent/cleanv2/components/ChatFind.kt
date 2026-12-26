package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.deepmemory.TextIndex

/** Pure search inside the open conversation; Arabic letters are compared without marks, like in the history. */
internal object ChatFind {
    fun places(messages: List<ChatMessage>, query: String): List<Int> {
        val wanted = TextIndex.normalize(query.trim())
        if (wanted.isEmpty()) return emptyList()
        return messages.indices.filter { at ->
            val message = messages[at]
            (message.attachments + message.outputs + message.content)
                .any { TextIndex.normalize(it).contains(wanted) }
        }
    }

    /** The next place in a ring: after the last comes the first. */
    fun step(current: Int, by: Int, count: Int): Int = if (count == 0) 0 else Math.floorMod(current + by, count)
}

/** "Search in this chat": the words, how many messages hold them, and up / down between them. */
@Composable
internal fun chatFindBar(messages: List<ChatMessage>, onShow: (Int?) -> Unit, start: String = "", onClose: () -> Unit) {
    var query by remember { mutableStateOf(start) }
    val places = remember(messages, query) { ChatFind.places(messages, query) }
    var at by remember(query) { mutableIntStateOf(0) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (start.isEmpty()) focus.requestFocus() }   // found from the list: no keyboard over it
    LaunchedEffect(places, at) { onShow(places.getOrNull(at)) }
    Surface(tonalElevation = 3.dp, color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).testTag("eagle-chat-find"),
            verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(query, { query = it }, Modifier.weight(1f).focusRequester(focus), singleLine = true,
                label = { Text(tr("ابحث في هذه المحادثة")) })
            Text(if (places.isEmpty()) "0" else "${at + 1}/${places.size}", Modifier.padding(horizontal = 6.dp),
                style = MaterialTheme.typography.labelMedium)
            IconButton(onClick = { at = ChatFind.step(at, -1, places.size) }, enabled = places.size > 1, modifier = Modifier.why(WhyNot.first((places.size <= 1) to tr("لا موضع آخر.")))) {
                Icon(Icons.Default.KeyboardArrowUp, tr("النتيجة السابقة")) }
            IconButton(onClick = { at = ChatFind.step(at, 1, places.size) }, enabled = places.size > 1, modifier = Modifier.why(WhyNot.first((places.size <= 1) to tr("لا موضع آخر.")))) {
                Icon(Icons.Default.KeyboardArrowDown, tr("النتيجة التالية")) }
            IconButton(onClick = { onShow(null); onClose() }) { Icon(Icons.Default.Close, tr("إغلاق")) }
        }
    }
}
