package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

/** The follow-up questions under the last answer; one tap sends it. */
@Composable
fun FollowUpChips(suggestions: List<String>, onPick: (String) -> Unit) {
    if (suggestions.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        suggestions.forEach { s -> SuggestionChip(onClick = { onPick(s) }, label = { Text(s, maxLines = 2) }) }
    }
}
