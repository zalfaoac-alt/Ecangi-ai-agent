package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * The reply while the model is still writing it. It is a draft: the checked answer replaces it when the turn ends,
 * and only an interrupted one stays in the conversation, marked as unfinished (InterruptedAnswer).
 */
internal object LiveDraft {
    const val MAX_CHARS = 6_000

    /** What the draft shows: the newest part when the text is very long, so the screen never stalls. */
    fun shown(text: String): String = if (text.length <= MAX_CHARS) text else "…" + text.takeLast(MAX_CHARS)
}

@Composable
internal fun liveDraft(text: String) {
    Text(
        LiveDraft.shown(text),
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        color = MaterialTheme.colorScheme.onSurface
    )
}
