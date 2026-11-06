package org.ecangi.agent

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle

/** Presentation-only parser: stored conversation text is never modified. */
internal fun renderBoldMarkdown(source: String): AnnotatedString = buildAnnotatedString {
    var cursor = 0
    while (cursor < source.length) {
        val open = source.indexOf("**", cursor)
        if (open < 0) { append(source.substring(cursor)); break }
        append(source.substring(cursor, open))
        val close = source.indexOf("**", open + 2)
        if (close <= open + 2) {
            append("**")
            cursor = open + 2
            continue
        }
        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
            append(source.substring(open + 2, close))
        }
        cursor = close + 2
    }
}

@Composable
fun ChatMessageText(content: String, modifier: Modifier = Modifier) {
    Text(text = renderBoldMarkdown(content), modifier = modifier)
}
