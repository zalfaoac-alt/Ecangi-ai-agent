package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.ecangi.agent.iaaa.cite.MarkdownFence

/**
 * The reply while the model is still writing it. It is a draft: the checked answer replaces it when the turn ends,
 * and only an interrupted one stays in the conversation, marked as unfinished (InterruptedAnswer).
 */
internal object LiveDraft {
    /** Its paragraphs. A finished one never changes again, so a long answer stays quick and its lines stay put. */
    fun blocks(text: String): List<String> {
        val done = mutableListOf<String>()
        val current = mutableListOf<String>()
        var fence: MarkdownFence? = null
        var gap = false
        for (line in text.lines()) {
            if (line.isBlank() && fence == null) {
                gap = current.isNotEmpty()
                continue
            }
            // An indented line after a gap still belongs to the list item above it.
            if (gap && line.first().isWhitespace()) current += ""
            else if (gap) {
                done += current.joinToString("\n")
                current.clear()
            }
            gap = false
            fence = MarkdownFence.advance(fence, line)
            current += line
        }
        if (current.isNotEmpty()) done += current.joinToString("\n")
        return done
    }
}

/** The whole draft, drawn as the answer will be: headings, lists and tables form while they are being written. */
@Composable
internal fun liveDraft(text: String) {
    val blocks = remember(text) { LiveDraft.blocks(text) }
    // Two blocks drawn apart keep the distance they have inside one answer.
    Column(Modifier.fillMaxWidth().testTag("eagle-live-draft"), verticalArrangement = Arrangement.spacedBy((-2).dp)) {
        blocks.forEachIndexed { index, block -> key(index) { RichMarkdown(block) } }
    }
}
