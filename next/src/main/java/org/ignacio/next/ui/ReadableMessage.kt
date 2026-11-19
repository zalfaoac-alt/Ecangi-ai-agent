package org.ignacio.next.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Mobile-friendly Markdown paragraphs, headings, code and scrollable table cells. */
@Composable
fun ReadableMessage(content: String, modifier: Modifier = Modifier) {
    val lines = content.lines().take(350)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        var codeMode = false
        for (line in lines) {
            val raw = line.trimEnd()
            if (raw.trimStart().startsWith(96.toChar().toString().repeat(3))) {
                codeMode = !codeMode
                continue
            }
            if (raw.isBlank()) {
                Spacer(Modifier.height(3.dp))
                continue
            }
            if (codeMode) {
                Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                    .background(MaterialTheme.colorScheme.surfaceVariant,
                        RoundedCornerShape(6.dp)).padding(6.dp)) {
                    Text(raw, fontSize = 12.sp, maxLines = 10)
                }
                continue
            }
            if (raw.trimStart().startsWith("|")) {
                val cells = raw.trim().trim('|').split("|")
                    .map { it.trim() }.take(7)
                if (cells.all { cell -> cell.all { c ->
                        c == '-' || c == ':' || c == ' ' } }) continue
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                    .background(MaterialTheme.colorScheme.surfaceVariant,
                        RoundedCornerShape(6.dp)).padding(5.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    cells.forEach { cell ->
                        Box(Modifier.widthIn(min = 90.dp, max = 180.dp)) {
                            Text(cell.removePrefix("**").removeSuffix("**"),
                                fontSize = 12.sp, lineHeight = 17.sp)
                        }
                    }
                }
                continue
            }
            val heading = raw.startsWith("#")
            val value = raw.trimStart('#', ' ').trim()
            val styled = buildAnnotatedString {
                value.split("**").forEachIndexed { index, chunk ->
                    if (index % 2 == 1) withStyle(
                        SpanStyle(fontWeight = FontWeight.Bold)) { append(chunk) }
                    else append(chunk)
                }
            }
            Text(styled, fontSize = if (heading) 16.sp else 14.sp,
                lineHeight = if (heading) 23.sp else 21.sp,
                fontWeight = if (heading) FontWeight.SemiBold else FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface)
        }
    }
}
