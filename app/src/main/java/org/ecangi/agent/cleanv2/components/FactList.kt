package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.ecangi.agent.iaaa.deepmemory.TextIndex

/** MEM-13: everything Eagle remembers can be reached here, however much it is: by its words, or page after page. */
internal object FactList {
    const val PAGE = 50
    /** A handful of lines needs no search field. */
    const val SEARCH_FROM = 9

    /** The facts whose present or earlier wording, or project, holds every word he typed. */
    fun matching(facts: List<FactStore.Fact>, words: String): List<FactStore.Fact> {
        val wanted = TextIndex.normalize(words).split(' ').filter { it.isNotBlank() }
        return if (wanted.isEmpty()) facts else facts.filter { fact ->
            val text = TextIndex.normalize((listOf(fact.text, fact.project) + fact.history.map { it.text }).joinToString(" "))
            wanted.all { it in text }
        }
    }
}

@Composable
internal fun factList(facts: List<FactStore.Fact>, row: @Composable (FactStore.Fact) -> Unit) {
    var words by remember { mutableStateOf("") }
    var shown by remember { mutableIntStateOf(FactList.PAGE) }
    if (facts.size >= FactList.SEARCH_FROM || words.isNotEmpty()) OutlinedTextField(words, { words = it; shown = FactList.PAGE },
        Modifier.fillMaxWidth(), label = { Text(tr("ابحث فيما يتذكره")) }, singleLine = true)
    val found = remember(facts, words) { FactList.matching(facts, words) }
    if (facts.isEmpty()) Text(tr("لا شيء بعد. قل لإيجل ما تريد أن يتذكره."))
    if (found.isEmpty() && words.isNotBlank()) Text(tr("لا شيء بهذه الكلمات."), Modifier.announced())
    found.take(shown).forEach { fact -> key(fact.id) { row(fact) } }
    if (found.size > shown) TextButton(onClick = { shown += FactList.PAGE }) {
        Text(tr("عرض المزيد (بقي %s)", found.size - shown)) }
}
