package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.ecangi.agent.iaaa.deepmemory.Preferences

internal fun likesLine(f: FactStore.Fact): Boolean = Preferences.isOne(f)

/** How he likes Eagle to work: what he said and what Eagle noticed, each to confirm, edit or remove. */
@Composable
internal fun preferencesCard(facts: List<FactStore.Fact>, store: FactStore, applied: (Boolean) -> Boolean,
    row: @Composable (FactStore.Fact) -> Unit) {
    var line by remember { mutableStateOf("") }
    Text(tr("كيف تحب أن يعمل Eagle"), style = MaterialTheme.typography.titleSmall)
    Text(tr("ما قلته أنت يُطبَّق فوراً، وما لاحظه Eagle مكتوب بجانبه «غير مؤكَّد» حتى تؤكده."), style =
        MaterialTheme.typography.bodySmall)
    facts.filter { !it.trashed && it.status != FactStore.Status.SUPERSEDED && likesLine(it) }.forEach { row(it) }
    OutlinedTextField(line, { line = it }, Modifier.fillMaxWidth(), label = { Text(tr("أضف تفضيلاً")) })
    TextButton(onClick = { if (line.isNotBlank() && applied(Preferences.said(store, line, line) != null)) line =
        "" }) { Text(tr("إضافة")) }
    Spacer(Modifier.height(12.dp))
}
